package app.cautley

import android.graphics.Matrix
import android.graphics.Path
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private enum class Tab(val says: String) { Layout("Layout"), Letters("Typeface"), Filling("Fill"), Colour("Colour"), Ticking("Seconds"), Date("Date") }

/** Something to choose on the dock's upper floor. If there is a reason [why] it cannot work, it is grey. */
private class Option(val says: String, val on: Boolean, val why: String? = null, val choose: () -> Unit, val draw: DrawScope.() -> Unit)

/** Changes the clock while it stands there: the dock grows a floor with everything it can be, and its own icons make way. */
@Composable
fun Editor(now: Long, choices: Choices, picture: Picture?, depth: Depth, stage: Stage, palette: Palette, night: Boolean, dusk: Boolean, tell: (String) -> Unit, wallpaper: () -> Unit) {
    val context = LocalContext.current
    val feel = LocalFeel.current
    val dp = stage.dp
    var tab by remember { mutableStateOf(Tab.Layout) }
    var sliding by remember { mutableStateOf(false) }
    /** What was just switched on may have nothing to show, as soon as that is known. */
    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(asked, depth.why, depth.out) {
        if (!asked || depth.why == null && !depth.out) return@LaunchedEffect
        asked = false
        depth.why?.let(tell)
    }

    val cut = Cut.of(context, choices.type)
    val digit = remember(cut) { cut["2"] }
    val digits = Cut.of(context, Type.Familjen)
    val small = Cut.small(context)
    val inks = remember(palette, picture, night, choices.fill) { Tint.entries.associateWith { choices.colours(context, picture, night, it, dusk).home } }
    val rainbow = remember(palette.dark, palette.photo) { List(37) { palette(oklch(.6f, .15f, it * 10f), palette.dark, palette.photo).ink } }

    val options = when (tab) {
        Tab.Layout -> Face.entries.map { face ->
            Option(face.says, face == choices.face, choose = { choices.face = face }) { layout(face, cut, now, context, palette.text) }
        }
        Tab.Letters -> Type.entries.map { type ->
            Option(type.says, type == choices.type, choose = { choices.type = type }) { if (choices.face.round) round(choices.face, type, now, palette.text) }
        }
        Tab.Filling -> {
            val behind = Option("Behind the subject", choices.behind && depth.why == null, depth.why, {
                choices.behind = !choices.behind || depth.why != null
                asked = choices.behind && depth.why == null
            }) { behind(digit, palette) }
            val bare = choices.bare(picture)
            val lamp = Option("Light up the subject", choices.lamp && choices.behind && depth.why == null && !bare, depth.why ?: "It needs the photo around the clock".takeIf { bare }, {
                choices.lamp = !choices.lamp || !choices.behind || depth.why != null
                if (choices.lamp) {
                    choices.behind = true
                    asked = depth.why == null
                    stage.evenings++
                }
            }) { lamp(digit, palette) }
            listOf(behind, lamp) + Fill.entries.map { fill ->
                Option(fill.says, fill == choices.fill, Depth.NO_PHOTO.takeIf { fill == Fill.Window && picture?.sharp == null }, { choices.fill = fill }) { filled(digit, fill, palette) }
            }
        }
        Tab.Colour -> Tint.entries.map { tint ->
            Option(tint.says, tint == choices.tint, choose = {
                if (tint == Tint.Hue) sliding = !sliding || choices.tint != Tint.Hue
                choices.tint = tint
            }) {
                if (tint == Tint.Hue) ring(rainbow) else swatch(tint, inks.getValue(tint), digit)
            }
        }
        Tab.Ticking -> Seconds.entries.map { seconds ->
            Option(seconds.says, seconds == choices.seconds, choose = { choices.seconds = seconds }) { ticking(seconds, digits, small, palette) }
        }
        Tab.Date -> Day.entries.map { day ->
            Option(day.says, day == choices.day, choose = { choices.day = day }) { dated(day, palette) }
        }
    }

    // The options, one after another from the right.
    Shelf(stage) {
        key(tab) {
            val come = remember { Animatable(0f) }
            LaunchedEffect(Unit) { come.animateTo(1f, spring(.72f, 260f)) }
            val slide = tab == Tab.Colour && sliding && choices.tint == Tint.Hue
            Row(
                Modifier.fillMaxSize().then(if (slide) Modifier else Modifier.horizontalScroll(rememberScrollState())).padding(horizontal = 10.dp),
                if (slide) Arrangement.Start else Arrangement.spacedBy(2.dp),
            ) {
                for ((i, it) in (if (slide) options.takeLast(1) else options).withIndex()) {
                    val type = if (tab == Tab.Letters && !choices.face.round) Type.entries[i] else null
                    val letter by produceState<Cut?>(null, type) { value = type?.let { withContext(Dispatchers.Default) { Cut.of(context, it) } } }
                    // What goes with any of the others stands a little apart.
                    Cell(it, palette, tell, (if (tab == Tab.Filling && i == 1) Modifier.padding(end = 12.dp) else Modifier).graphicsLayer {
                        val t = (come.value * (1 + i * .12f) - i * .12f).coerceAtLeast(0f)
                        translationX = (1 - t) * 40 * dp
                        alpha = t.coerceAtMost(1f)
                    }, { if (it.why == Depth.NO_PHOTO) wallpaper() }) { letter?.let { put(it["2"], 25 * density, palette.text, 30 * density) } }
                }
                if (slide) Slider(choices.hue / 360, "Colour", Modifier.weight(1f).padding(start = 6.dp, end = 12.dp), choose = { choices.hue = it * 360 }) { inset, y, x ->
                    drawRoundRect(Brush.horizontalGradient(rainbow, inset, size.width - inset), Offset(0f, y - inset), Size(size.width, 2 * inset), CornerRadius(inset))
                    rainbow[(x * 36).roundToInt().coerceIn(0, 36)]
                }
            }
        }
    }

    // Only what makes a difference: there may be a single place for the clock, and no photo around it to blur.
    val deep = depth.hides.size > 1
    val soft = choices.tint != Tint.Block || choices.window(picture)
    val more = tab == Tab.Filling && depth.out && (deep || soft)
    DisposableEffect(more) {
        stage.more = more
        onDispose { stage.more = false }
    }
    if (more || stage.unfolded() > 0) Row(
        Modifier
            .offset { stage.glass.let { IntOffset(it.left.roundToInt(), it.top.roundToInt()) } }
            .width(Dp(stage.dockWide / dp)).height(MORE.dp).padding(horizontal = 22.dp)
            .graphicsLayer { alpha = smooth(.35f, .8f, stage.motion.look) * smooth(.3f, 1f, stage.unfolded()) },
        Arrangement.spacedBy(20.dp),
    ) {
        val far = depth.hides
        if (deep) Dial("Depth", depth.at, far.lastIndex, palette, { choices.hides = far[it] }) { i, at ->
            // The further, the smaller. The usual one has a ring.
            val by = lerp(3.4f, 1.6f, i.toFloat() / far.lastIndex) * density
            drawCircle(palette.text, by, at, .6f)
            if (far[i] == .5f) drawCircle(palette.text, by + 2.6f * density, at, .6f, Stroke(1.2f * density))
        }
        if (soft) Dial("Blur", choices.blur, BLURS, palette, { choices.blur = it }) { i, at ->
            val by = (2.2f + i) * density
            drawCircle(Brush.radialGradient(0f to palette.text, 1 - i / BLURS.toFloat() * .99f to palette.text, 1f to Color.Transparent, center = at, radius = by), by, at, .6f)
        }
    }

    // What there is to change. They come up as the dock's own icons go down.
    Tab.entries.forEachIndexed { i, it ->
        val on by animateFloatAsState(if (it == tab) 1f else 0f, spring(.6f, 600f))
        val measurer = rememberTextMeasurer()
        // It is an icon, and no bigger than the others when letters are.
        val size = with(LocalDensity.current) { 19.dp.toSp() }
        val letters = remember(size) { measurer.measure("Aa", TextStyle(fontFamily = Body.fontFamily, fontWeight = FontWeight.SemiBold, fontSize = size)) }
        Place(i, it.says, stage, Modifier.semantics { selected = it == tab }, {
            feel.press()
            sliding = false
            tab = it
        }) {
            val colour = lerp(palette.quiet, palette.ink, on.coerceIn(0f, 1f))
            scale(1 + .12f * on) {
                when (it) {
                    Tab.Layout -> clock(colour)
                    Tab.Letters -> drawText(letters, colour, center - Offset(letters.size.width / 2f, letters.size.height / 2f))
                    Tab.Filling -> drop(colour)
                    Tab.Colour -> paints(colour)
                    Tab.Ticking -> watch(colour)
                    Tab.Date -> calendar(colour)
                }
            }
        }
    }
    Place(PLACES - 1, "Wallpaper", stage, Modifier, {
        feel.press()
        wallpaper()
    }) { landscape(palette.quiet) }
    Finish(stage, palette)
}

/** One thing to choose. What is chosen stands on a tile. */
@Composable
private fun Cell(it: Option, palette: Palette, tell: (String) -> Unit, modifier: Modifier = Modifier, tapped: () -> Unit = {}, over: DrawScope.() -> Unit = {}) {
    val feel = LocalFeel.current
    val on by animateFloatAsState(if (it.on) 1f else 0f, spring(.6f, 600f))
    val able = animateFloatAsState(if (it.why == null) 1f else .32f)
    Canvas(
        modifier
            .width(CELL.dp).fillMaxHeight()
            .graphicsLayer { alpha = able.value }
            .semantics {
                contentDescription = it.says
                selected = it.on
                it.why?.let { why -> stateDescription = why }
            }
            .clickable(null, null, role = Role.RadioButton) {
                if (it.why == null) feel.press() else tell(it.why)
                // The wallpaper it still needs is chosen next.
                if (it.why == null || it.why == Depth.NO_PHOTO) it.choose()
                tapped()
            },
    ) {
        drawContext.transform.translate(0f, 1.5f * density)
        if (on > .01f) {
            val side = (36 + 14 * on) * density
            drawRoundRect(
                palette.chosen, Offset(center.x - side / 2, center.y - side / 2), Size(side, side), CornerRadius(side * .31f),
                alpha = on.coerceIn(0f, 1f),
            )
        }
        it.draw(this)
        over()
    }
}

/** The upper floor of the dock, with what there is to choose from. */
@Composable
fun Shelf(stage: Stage, content: @Composable () -> Unit) = Box(
    Modifier
        .offset { stage.glass.let { IntOffset(it.left.roundToInt(), (it.top + MORE * stage.dp * stage.unfolded() * stage.motion.look).roundToInt()) } }
        .width(Dp(stage.dockWide / stage.dp)).height(ROOM.dp)
        .graphicsLayer {
            shape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)
            clip = true
            alpha = smooth(.35f, .8f, stage.motion.look)
        },
) { content() }

@Composable
fun Finish(stage: Stage, palette: Palette) {
    val feel = LocalFeel.current
    Place(PLACES, "Done", stage, Modifier, {
        feel.land()
        stage.motion.moveLook(false)
    }) {
        val r = 8 * density
        drawPath(
            androidx.compose.ui.graphics.Path().apply {
                moveTo(center.x - r, center.y + r * .05f)
                lineTo(center.x - r * .3f, center.y + r * .72f)
                lineTo(center.x + r, center.y - r * .62f)
            },
            palette.text, style = Stroke(2.4f * density, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

const val CELL = 54
/** The last place along the dock while something is being changed, which puts it all away. */
const val PLACES = 7
fun Stage.place(i: Int) = lerp(slot(0), slot(TOP), i / PLACES.toFloat())

/** What is chosen stands out from glass, in light and in dark. */
private val Palette.chosen get() = lerp(if (dark) Color(0xFF333338) else Color.White, ink, if (dark) .3f else .26f)

/** One of the places along the dock, for something to tap. */
@Composable
fun Place(i: Int, says: String, stage: Stage, modifier: Modifier, tap: () -> Unit, draw: DrawScope.() -> Unit) = Canvas(
    modifier
        .offset {
            IntOffset((stage.place(i) - 22 * stage.dp).roundToInt(), (stage.dock - 28 * stage.dp).roundToInt())
        }
        .size(44.dp, 56.dp)
        .graphicsLayer {
            val t = smooth(.2f + i * .05f, .65f + i * .05f, stage.motion.look)
            scaleX = t
            scaleY = t
            translationY = (1 - t) * 18 * stage.dp
        }
        .semantics { contentDescription = says }
        .clickable(null, null, onClick = tap),
) { draw() }

/** One of a few, with a word that says of what. */
@Composable
private fun RowScope.Dial(says: String, at: Int, last: Int, palette: Palette, choose: (Int) -> Unit, dot: DrawScope.(i: Int, at: Offset) -> Unit) = Box(Modifier.weight(1f)) {
    BasicText(says, Modifier.padding(start = 4.dp, top = 20.dp).clearAndSetSemantics {}, Body.copy(color = palette.quiet, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
    Slider(at / last.toFloat(), says, Modifier, last, true, { choose((it * last).roundToInt()) }) { inset, y, _ ->
        val half = 11 * density
        drawRoundRect(palette.text, Offset(inset - half, y - half), Size(size.width - 2 * (inset - half), 2 * half), CornerRadius(half), alpha = .12f)
        for (i in 0..last) dot(i, Offset(lerp(inset, size.width - inset, i / last.toFloat()), y))
        palette.ink
    }
}

/** From 0 to 1, with so many [steps] to feel, or only those if it [snaps]. What there is to choose from is drawn from [inset] on around y, as far as x and beyond. That says what colour the knob has. */
@Composable
private fun Slider(value: Float, says: String, modifier: Modifier, steps: Int = 12, snaps: Boolean = false, choose: (Float) -> Unit, draw: DrawScope.(inset: Float, y: Float, x: Float) -> Color) {
    val feel = LocalFeel.current
    val at by animateFloatAsState(value, spring(.8f, 1200f, .0005f))
    val now by rememberUpdatedState(value)
    val to by rememberUpdatedState(choose)
    fun near(it: Float) = it.coerceIn(0f, 1f).let { if (snaps) (it * steps).roundToInt() / steps.toFloat() else it }
    val half = if (snaps) 14f else 18.5f
    Canvas(
        modifier.fillMaxSize()
            .semantics {
                contentDescription = says
                progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f, if (snaps) steps - 1 else 0)
                setProgress { to(near(it)); true }
            }
            .pointerInput(steps, snaps) {
                val inset = 14 * density
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    var last = now
                    fun follow(x: Float) {
                        val next = near((x - inset) / (size.width - 2 * inset))
                        if (abs(next - last) < .004f && next > 0 && next < 1 || next == last) return
                        if ((next * steps + .01f).toInt() != (last * steps + .01f).toInt()) feel.step()
                        last = next
                        to(next)
                    }
                    follow(down.position.x)
                    drag(down.id) {
                        it.consume()
                        follow(it.position.x)
                    }
                }
            },
    ) {
        val inset = 14 * density
        // The word above a small one can be touched as well.
        val y = if (snaps) size.height - 18 * density else center.y + 1.5f * density
        val colour = draw(inset, y, at)
        val x = lerp(inset, size.width - inset, at)
        drawCircle(Color.Black.copy(alpha = .16f), (half + 1) * density, Offset(x, y + density))
        drawCircle(Color.White, half * density, Offset(x, y))
        drawCircle(colour, (half - 4) * density, Offset(x, y))
    }
}

/** Draws [glyph] in the middle, [tall] and no wider than [wide]. */
private fun DrawScope.put(glyph: Glyph, tall: Float, colour: Color, wide: Float = tall * 1.3f, at: Offset = center, line: Float = 0f, blend: BlendMode = BlendMode.SrcOver) {
    val by = min(tall / glyph.high, wide / (glyph.right - glyph.left))
    val path = Path()
    glyph.path.transform(Matrix().apply {
        setTranslate(-(glyph.left + glyph.right) / 2, glyph.high / 2)
        postScale(by, by)
        postTranslate(at.x, at.y)
    }, path)
    drawPath(path.asComposePath(), colour, style = if (line > 0) Stroke(line, join = StrokeJoin.Round) else androidx.compose.ui.graphics.drawscope.Fill, blendMode = blend)
}

/** The clock in this layout, small. */
private fun DrawScope.layout(face: Face, cut: Cut, now: Long, context: android.content.Context, colour: Color) {
    if (face == Face.Corner) {
        val box = Size(25 * density, 36 * density)
        val from = center - Offset(box.width / 2, box.height / 2)
        drawRoundRect(colour, from, box, CornerRadius(6 * density), Stroke(1.8f * density), alpha = .5f)
        drawRoundRect(colour, from + Offset(5 * density, 6 * density), Size(11 * density, 5 * density), CornerRadius(1.5f * density))
        return
    }
    val wide = if (face == Face.Line) 40 * density else 33 * density
    val form = form(Wish(face, cut, cut, if (face == Face.Words) listOf("ten", "past", "six") else context.said(now, face, true)), wide, wide * 2, wide / 350)
    val seen = form.rest.box.run { if (face == Face.Sun) copy(bottom = 0f) else this }
    val foot = Offset(center.x - seen.center.x, center.y - seen.center.y)
    val hands = Hands(now)
    val matrix = Matrix()
    val path = Path()
    clipRect(bottom = if (face == Face.Sun) foot.y else size.height) {
        for (mark in form.places) {
            cut.lay(mark, mark.says, drawn(mark.says, cut.type, hands), foot + mark.at, 1f, matrix, path)
            drawPath(path.asComposePath(), colour)
        }
    }
    if (face == Face.Sun) drawLine(colour, Offset(center.x - 17 * density, foot.y + 3.5f * density), Offset(center.x + 17 * density, foot.y + 3.5f * density), 2.4f * density, StrokeCap.Round)
}

/** What a typeface makes of the dial or the sun, small. */
private fun DrawScope.round(face: Face, type: Type, now: Long, colour: Color) {
    val path = Path()
    drawn(if (face == Face.Sun) SUN else DIAL, type, Hands(now))!!.transform(Matrix().apply { setScale(32 * density, 32 * density); postTranslate(center.x, center.y + 16 * density) }, path)
    drawPath(path.asComposePath(), colour)
}

private fun DrawScope.filled(digit: Glyph, fill: Fill, palette: Palette) {
    val tall = 25 * density
    when (fill) {
        Fill.Solid -> put(digit, tall, palette.text)
        Fill.Outline -> put(digit, tall, palette.text, line = 1.7f * density)
        Fill.Glass -> {
            put(digit, tall, palette.text.copy(alpha = .3f))
            put(digit, tall, palette.text.copy(alpha = .75f), line = .9f * density)
        }
        Fill.Window -> through { cutOut ->
            val side = 34 * density
            drawRoundRect(palette.text, center - Offset(side / 2, side / 2), Size(side, side), CornerRadius(side * .31f))
            put(digit, tall * .82f, Color.Black, blend = cutOut)
        }
    }
}

/** A digit, and somebody in front of it. */
private fun DrawScope.behind(digit: Glyph, palette: Palette) = through { cutOut ->
    put(digit, 27 * density, palette.text, at = center - Offset(3 * density, 2 * density))
    val head = center + Offset(5 * density, 1 * density)
    fun person(more: Float, colour: Color, blend: BlendMode) {
        drawCircle(colour, 4.6f * density + more, head, blendMode = blend)
        drawRoundRect(
            colour, head + Offset(-8.5f * density - more, 6.4f * density - more), Size(17 * density + 2 * more, 12 * density + 2 * more), CornerRadius(8.5f * density + more),
            blendMode = blend,
        )
    }
    clipRect(bottom = center.y + 15.5f * density) {
        person(1.8f * density, Color.Black, cutOut)
        person(0f, palette.ink, BlendMode.SrcOver)
    }
}

/** A digit that shines. */
private fun DrawScope.lamp(digit: Glyph, palette: Palette) {
    drawCircle(Brush.radialGradient(listOf(palette.ink.copy(alpha = .55f), Color.Transparent), center, 21 * density), 21 * density)
    put(digit, 22 * density, palette.text)
}

/** For drawings with a part cut out of them. */
private fun DrawScope.through(draw: DrawScope.(BlendMode) -> Unit) {
    drawContext.canvas.saveLayer(Rect(Offset.Zero, size), androidx.compose.ui.graphics.Paint())
    draw(BlendMode.Clear)
    drawContext.canvas.restore()
}

private fun DrawScope.swatch(tint: Tint, palette: Palette, digit: Glyph) {
    val r = 14 * density
    if (tint == Tint.Block) {
        drawRoundRect(palette.ground, center - Offset(r * 1.1f, r * 1.1f), Size(r * 2.2f, r * 2.2f), CornerRadius(r * .7f))
        return put(digit, r * 1.25f, palette.ink)
    }
    val parts = if (tint == Tint.Four) palette.inks else if (tint == Tint.Two) listOf(palette.ink(0), palette.ink(2)) else listOf(palette.ink)
    val turn = 360f / parts.size
    parts.forEachIndexed { i, it -> drawArc(it, 180f + i * turn, turn, true, center - Offset(r, r), Size(2 * r, 2 * r)) }
}

private fun DrawScope.ring(colours: List<Color>) =
    drawCircle(Brush.sweepGradient(colours, center), 11.5f * density, style = Stroke(5.5f * density))

/** How each way of counting looks on a single digit. */
private fun DrawScope.ticking(seconds: Seconds, cut: Cut, small: Cut, palette: Palette) {
    val dp = density
    val seven = cut["7"]
    val tall = 25 * dp
    val pale = palette.text.copy(alpha = .4f)
    fun disc(at: Offset, r: Float = 7.5f * dp) {
        drawCircle(palette.ink, r, at)
        count(small, 38, at + Offset(0f, r * .35f), r * .98f, palette.ground)
    }
    fun risen() {
        put(seven, tall, pale)
        clipRect(top = center.y + 2 * dp) { put(seven, tall, palette.text) }
    }
    when (seconds) {
        Seconds.None -> put(seven, tall, palette.text)
        Seconds.Punched -> through { cutOut ->
            drawRoundRect(palette.text, center - Offset(14 * dp, 14 * dp), Size(28 * dp, 28 * dp), CornerRadius(8 * dp))
            for ((i, it) in listOf("3", "8").withIndex()) put(small[it], 10.5f * dp, Color.Black, at = center + Offset((i - .5f) * 9.4f * dp, 0f), blend = cutOut)
        }
        Seconds.Full -> for ((i, it) in listOf("10", "27", "38").withIndex())
            put(cut[it], 9.5f * dp, if (i == 2) palette.ink else palette.text, at = center + Offset(0f, (i - 1) * 12 * dp))
        Seconds.Level -> {
            risen()
            disc(center + Offset(9 * dp, 2 * dp))
        }
        Seconds.Woven -> through { _ ->
            put(seven, tall * 1.1f, palette.text)
            for (i in -4..4) drawLine(Color.Black, Offset(0f, center.y + (i + .5f) * 4 * dp), Offset(size.width, center.y + (i + .5f) * 4 * dp), 1.5f * dp, blendMode = BlendMode.Clear)
        }
        Seconds.Tape -> {
            for (side in listOf(-1, 1)) put(small[if (side < 0) "7" else "9"], 9 * dp, pale, at = center + Offset(side * 15 * dp, 0f))
            drawCircle(palette.ink, 9.5f * dp)
            put(small["8"], 9.5f * dp, palette.ground)
        }
        Seconds.Travel -> {
            for (side in listOf(-1, 1)) drawRoundRect(pale, center + Offset(-14 * dp, side * 12 * dp - 3.5f * dp), Size(28 * dp, 7 * dp), CornerRadius(2.5f * dp))
            disc(center + Offset(4 * dp, 0f), 7 * dp)
        }
        Seconds.Perched -> {
            put(seven, tall * .86f, palette.text, at = center + Offset(-2 * dp, 4.5f * dp))
            count(cut, 38, center + Offset(9 * dp, -9 * dp), 10.5f * dp, palette.ink)
        }
        Seconds.Rise -> risen()
        Seconds.Weight -> {
            put(seven, tall, pale, at = center - Offset(8.5f * dp, 0f), line = 1.2f * dp)
            put(seven, tall, palette.text, at = center + Offset(7.5f * dp, 0f))
        }
        Seconds.Shadow -> {
            for (i in 1..8) put(seven, tall, pale.copy(alpha = .12f), at = center + Offset(i * dp, i * .8f * dp) - Offset(3 * dp, 2 * dp))
            put(seven, tall, palette.text, at = center - Offset(3 * dp, 2 * dp))
        }
    }
}

/** Two lines of a clock, and where the date goes. */
private fun DrawScope.dated(day: Day, palette: Palette) {
    val dp = density
    fun bar(y: Float, tall: Float, colour: Color, wide: Float = 28f) =
        drawRoundRect(colour, Offset(center.x - 14 * dp, center.y + (y - tall / 2) * dp), Size(wide * dp, tall * dp), CornerRadius(min(tall / 2, 3f) * dp))
    val clock = palette.text.copy(alpha = .4f)
    val down = if (day == Day.None || day == Day.Between) 0f else 5f
    val apart = if (day == Day.Between) 9.5f else 6f
    bar(down - apart, 9.5f, clock)
    bar(down + apart, 9.5f, clock)
    when (day) {
        Day.None -> {}
        Day.Line -> bar(-11f, 3.4f, palette.text, 16f)
        Day.Between -> bar(0f, 3.4f, palette.text)
        Day.Row -> bar(-12.5f, 9.5f, palette.text)
        Day.Week -> for (i in 0..4) drawCircle(palette.text, (if (i == 2) 3.4f else 1.5f) * dp, center + Offset((i - 2) * 6.2f * dp, -11.5f * dp))
    }
}

private fun DrawScope.watch(colour: Color) {
    val at = center + Offset(0f, 1.6f * density)
    drawCircle(colour, 8.6f * density, at, style = Stroke(2.1f * density))
    drawLine(colour, at, at - Offset(0f, 4.6f * density), 2.1f * density, StrokeCap.Round)
    drawLine(colour, at + Offset(-2.4f * density, -12.4f * density), at + Offset(2.4f * density, -12.4f * density), 2.1f * density, StrokeCap.Round)
}

private fun DrawScope.landscape(colour: Color) = through { cutOut ->
    val r = 9.5f * density
    drawRoundRect(colour, center - Offset(r, r), Size(2 * r, 2 * r), CornerRadius(4.4f * density))
    drawPath(
        androidx.compose.ui.graphics.Path().apply {
            moveTo(center.x - r * .72f, center.y + r * .62f)
            lineTo(center.x - r * .2f, center.y - r * .12f)
            lineTo(center.x + r * .12f, center.y + r * .28f)
            lineTo(center.x + r * .3f, center.y + r * .08f)
            lineTo(center.x + r * .72f, center.y + r * .62f)
            close()
        },
        Color.Black, blendMode = cutOut,
    )
    drawCircle(Color.Black, r * .17f, center + Offset(r * .36f, -r * .4f), blendMode = cutOut)
}

private fun DrawScope.calendar(colour: Color) = through { cutOut ->
    val r = 9 * density
    drawRoundRect(colour, center - Offset(r, r * .9f), Size(2 * r, 1.95f * r), CornerRadius(3.4f * density))
    drawRoundRect(Color.Black, center - Offset(r - 2.1f * density, r * .28f), Size(2 * r - 4.2f * density, 1.33f * r - 2.1f * density), CornerRadius(1.6f * density), blendMode = cutOut)
    for (side in listOf(-1, 1)) drawLine(colour, center + Offset(side * r * .5f, -r * 1.2f), center + Offset(side * r * .5f, -r * .8f), 2.1f * density, StrokeCap.Round)
}

fun DrawScope.clock(colour: Color) = through { cutOut ->
    drawCircle(colour, 10 * density)
    val hands = androidx.compose.ui.graphics.Path().apply {
        moveTo(center.x, center.y - 5.6f * density)
        lineTo(center.x, center.y)
        lineTo(center.x + 3.9f * density, center.y + 2.3f * density)
    }
    drawPath(hands, Color.Black, style = Stroke(2 * density, cap = StrokeCap.Round, join = StrokeJoin.Round), blendMode = cutOut)
}

/** A drop, half full. */
private fun DrawScope.drop(colour: Color) {
    val r = 7.4f * density
    val at = center + Offset(0f, 2.6f * density)
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(at.x, at.y - r * 1.75f)
        cubicTo(at.x + r * .42f, at.y - r * 1.15f, at.x + r, at.y - r * .62f, at.x + r, at.y)
        arcTo(Rect(at, r), 0f, 180f, false)
        cubicTo(at.x - r, at.y - r * .62f, at.x - r * .42f, at.y - r * 1.15f, at.x, at.y - r * 1.75f)
        close()
    }
    drawPath(path, colour, style = Stroke(2 * density, join = StrokeJoin.Round))
    clipRect(top = at.y - r * .1f) { drawPath(path, colour) }
}

/** A palette. */
private fun DrawScope.paints(colour: Color) = through { cutOut ->
    drawCircle(colour, 10 * density)
    for ((x, y) in listOf(-5.6f to .2f, -2.9f to -4.7f, 2.9f to -4.7f, 5.6f to .2f))
        drawCircle(Color.Black, 1.75f * density, center + Offset(x * density, y * density), blendMode = cutOut)
    drawCircle(Color.Black, 3.2f * density, center + Offset(3.4f * density, 7 * density), blendMode = cutOut)
}
