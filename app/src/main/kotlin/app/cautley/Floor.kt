package app.cautley

import android.content.Intent
import android.graphics.drawable.Icon
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private const val EDGE = 12

/**
 * The dock's upper floor. Everything on it comes in from the right, one after another:
 * whatever is playing, then other apps' widgets, then a place to add one.
 */
@Composable
fun Floor(
    pager: PagerState, music: Music, widgets: Widgets, ids: List<Int>, extras: List<Extra>, stage: Stage, palette: Palette,
    open: (String, Rect) -> Unit, add: () -> Unit, tell: (Note) -> Unit, closed: () -> Unit,
) {
    val feel = LocalFeel.current
    val motion = stage.motion
    if (stage.size.width == 0f) return
    val shown by remember { derivedStateOf { motion.card > .01f && motion.open < .3f } }
    val wide = stage.dockWide
    if (shown) {
        val back = remember { Back(motion, wide, closed) }
        Box(
            Modifier
                .offset { stage.glass.let { IntOffset(it.left.roundToInt(), it.top.roundToInt()) } }
                .width(Dp(wide / stage.dp))
                .height(Dp(stage.tallest / stage.dp) + (EDGE + GRIP + TOOLS).dp)
                .graphicsLayer {
                    val fit = stage.fit
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = fit
                    scaleY = fit
                    shape = Upper(stage.rise / fit, stage.round / fit)
                    clip = true
                    translationX = (1 - motion.card).coerceAtLeast(0f) * 60 * stage.dp
                    alpha = if (stage.posing) 0f else smooth(.3f, .9f, motion.card)
                }
                .nestedScroll(back)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                            motion.touched = SystemClock.uptimeMillis()
                        }
                    }
                },
        ) {
            HorizontalPager(
                pager, Modifier.fillMaxSize(), userScrollEnabled = motion.cardOpen && widgets.editing == null, verticalAlignment = Alignment.Top,
                key = { ids.getOrNull(it - 1) ?: -it },
            ) { page ->
                when (page) {
                    0 -> Playing(music, extras, stage, palette, open)
                    ids.size + 1 -> Box(
                        Modifier.fillMaxWidth().height(ROOM.dp).clickable(null, null, onClick = add), Alignment.Center,
                    ) { BasicText("Add widget", style = Body.copy(color = palette.text)) }
                    else -> key(ids[page - 1], palette) {
                        val id = ids[page - 1]
                        val room = wide / stage.dp - 2 * EDGE
                        val edited = widgets.edited == id
                        Column {
                            Box(
                                Modifier.fillMaxWidth().pointerInput(id) { stretch(id, widgets, stage, feel) }
                                    .drawBehind {
                                        val t = if (edited) motion.edit.coerceIn(0f, 1f) else 0f
                                        val half = 18 * density * t
                                        if (t > .01f) drawLine(
                                            palette.quiet, Offset(center.x - half, (EDGE + GRIP) / 2f * density), Offset(center.x + half, (EDGE + GRIP) / 2f * density),
                                            4 * density, StrokeCap.Round, alpha = t,
                                        )
                                    }
                                    .layout { measurable, constraints ->
                                        val top = (EDGE + if (edited) GRIP * motion.edit else 0f).dp.roundToPx()
                                        val placed = measurable.measure(constraints)
                                        layout(placed.width, placed.height + top) { placed.place(0, top) }
                                    },
                            ) {
                                AndroidView(
                                    { widgets.view(id, palette) },
                                    Modifier.padding(horizontal = EDGE.dp).fillMaxWidth()
                                        .layout { measurable, constraints ->
                                            val tall = widgets.tall(id).dp.roundToPx()
                                            val placed = measurable.measure(constraints.copy(minHeight = tall, maxHeight = tall))
                                            layout(placed.width, tall) { placed.place(0, 0) }
                                        }
                                        .graphicsLayer {
                                            val t = if (edited) motion.edit else 0f
                                            scaleX = 1 - .045f * t
                                            scaleY = scaleX
                                            shape = CORNERS
                                            clip = true
                                        },
                                    update = { widgets.fit(it, room, widgets.kept(id)) },
                                )
                            }
                            val tools by remember { derivedStateOf { motion.edit > .01f } }
                            if (edited && tools) Row(
                                Modifier.fillMaxWidth().height(TOOLS.dp).padding(horizontal = 6.dp)
                                    .graphicsLayer { alpha = smooth(.3f, 1f, motion.edit); translationY = (1 - motion.edit) * 24 * density },
                            ) {
                                if (page > 1) Act("Left", palette, { arrow(it, -1) }) { widgets.move(id, -1) }
                                if (page < ids.size) Act("Right", palette, { arrow(it, 1) }) { widgets.move(id, 1) }
                                if (remember { widgets.mayChange(id) }) Act("Set up", palette, { sliders(it) }) { widgets.change(id) }
                                Act("Remove", palette, { bin(it) }) { tell(widgets.remove(id)) }
                                Act("Done", palette, { tick(it) }) { widgets.edit(null) }
                            }
                        }
                    }
                }
            }
        }
    }
    Chevron(pager, music, stage, palette)
}

/** How tall each page needs the floor to be, in dp. The first has the player, with this [much] of a second row. */
fun Widgets.floor(page: Int, ids: List<Int>, edit: Float, much: Float): Float {
    val id = ids.getOrNull(page - 1) ?: return ROOM + if (page == 0) EXTRAS * much else 0f
    return tall(id) + EDGE + if (id == edited) (GRIP + TOOLS) * edit else 0f
}

/** Held, a widget can be changed. From then on a finger anywhere on it moves its top edge. */
private suspend fun PointerInputScope.stretch(id: Int, widgets: Widgets, stage: Stage, feel: Feel) = awaitEachGesture {
    val down = awaitFirstDown(false, PointerEventPass.Initial)
    if (widgets.editing != id) {
        val early = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            do {
                val now = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == down.id }
            } while (now != null && now.pressed && (now.position - down.position).getDistance() < viewConfiguration.touchSlop)
        }
        if (early != null) return@awaitEachGesture
        feel.lift()
        widgets.edit(id)
    } else down.consume()
    val from = widgets.tall(id)
    var moved = 0f
    var step = 0
    while (true) {
        val now = awaitPointerEvent(PointerEventPass.Initial).changes.find { it.id == down.id } ?: break
        moved -= now.positionChange().y / density
        now.consume()
        if (!now.pressed) break
        if (abs(moved) < 6 && step == 0) continue
        val tall = (from + moved).coerceIn(LOW, stage.tallest / stage.dp)
        widgets.pull(tall)
        val here = (tall / 24).roundToInt()
        if (step != here && step != 0) feel.step()
        step = here
    }
    if (step == 0) return@awaitEachGesture
    widgets.settle()
    feel.land()
}

/** The least a widget can be, the room for the grip above it, and for what can be done with it below. All in dp. */
private const val LOW = 48f
private const val GRIP = 14
private const val TOOLS = 76
/** The room for a row of buttons, once there are too many to stand beside the words, and how tall a finger finds each. */
private const val EXTRAS = 48
private const val PRESS = 56
private val CORNERS = RoundedCornerShape((38 - EDGE).dp)

/** The part of the floor that is up, with the dock's own corners. */
private data class Upper(val tall: Float, val round: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) = Outline.Rounded(
        CornerRadius(round).let { RoundRect(Rect(0f, 0f, size.width, tall.coerceIn(0f, size.height)), it, it) },
    )
}

/** Swiping back past the first page lowers the floor. */
private class Back(private val motion: Motion, private val wide: Float, private val closed: () -> Unit) : NestedScrollConnection {
    private var pulling = false

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (!pulling || source != NestedScrollSource.UserInput) return Offset.Zero
        motion.pullCard(-available.x / wide * 1.6f)
        if (motion.card >= 1f && available.x < 0) pulling = false
        return available
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.x <= 0 || !motion.cardOpen) return Offset.Zero
        pulling = true
        motion.pullCard(-available.x / wide * 1.6f)
        return available
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!pulling) return Velocity.Zero
        pulling = false
        motion.settleCard(-available.x / wide)
        if (!motion.cardOpen) closed()
        return available
    }
}

/** At the end of the dock: a chevron, or the cover of whatever is playing. The cover moves into the player and leaves the chevron. */
@Composable
private fun Chevron(pager: PagerState, music: Music, stage: Stage, palette: Palette) = Canvas(Modifier.fillMaxSize()) {
    val motion = stage.motion
    val dp = stage.dp
    val here = (1 - smooth(0f, .2f, motion.open)) * lerp(.6f, 1f, stage.landed(TOP)) * stage.aside(TOP)
    if (here <= .01f) return@Canvas
    val t = motion.card.coerceIn(0f, 1f)
    val seat = stage.seat(TOP)
    val cover = music.cover
    val loud = cover != null && music.playing

    val size = 6.5f * dp * here * if (loud) smooth(.5f, 1f, t) else 1f
    val tall = size * .52f * (1 - 2 * t)
    if (size > .5f) drawPath(Path().apply {
        moveTo(seat.x - size, seat.y + tall)
        lineTo(seat.x, seat.y - tall)
        lineTo(seat.x + size, seat.y + tall)
    }, palette.quiet, style = Stroke(size * .37f, cap = StrokeCap.Round, join = StrokeJoin.Round))

    val scrolled = (pager.currentPage + pager.currentPageOffsetFraction) * stage.glass.width * t
    if (cover == null || t == 0f && !loud || scrolled >= stage.glass.width) return@Canvas
    val home = stage.cover
    val at = lerp(seat, home.center, smooth(0f, 1f, t)) - Offset(scrolled, 0f)
    val side = lerp(if (loud) 32 * dp else 0f, home.width, t) * here
    if (side < 1) return@Canvas
    val shape = Path().apply { addRoundRect(RoundRect(Rect(at, side / 2), CornerRadius(side * .3f))) }
    clipPath(shape) { translate(at.x - side / 2, at.y - side / 2) { cover(cover, Size(side, side)) } }
}

@Composable
private fun Playing(music: Music, extras: List<Extra>, stage: Stage, palette: Palette, open: (String, Rect) -> Unit) {
    val context = LocalContext.current
    val track = music.track
    if (!music.allowed) return Box(
        Modifier.fillMaxWidth().height(ROOM.dp).clickable(null, null) { context.askForNotices() }, Alignment.Center,
    ) { BasicText("Show music", style = Body.copy(color = palette.text)) }
    val more by animateFloatAsState(if (extras.isEmpty()) 0f else 1f, spring(.8f, 380f))
    // Those that go stay until their row has closed.
    val last = remember { arrayOf(extras) }
    if (extras.isNotEmpty()) last[0] = extras
    // Every button stands right above one of the dock's icons. The first of them takes the words' place, until there is a row for them all.
    val step = stage.pitch / stage.dp
    val button = min(step * .8f, 72f)
    fun at(i: Int, low: Float) = Modifier.offset(Dp(stage.inset(i) / stage.dp - button / 2), Dp(lerp(ROOM / 2f, ROOM + EXTRAS / 2f - 12, low) - PRESS / 2f)).width(button.dp)
    val first = if (music.live) TOP - 1 else TOP
    val start = if (track == null || music.cover == null) 24f else 87f
    val end = lerp(stage.dockWide / stage.dp - stage.inset(first) / stage.dp + button / 2, 24f, more.coerceIn(0f, 1f))
    Box(Modifier.fillMaxWidth().height((ROOM + EXTRAS * more).dp)) {
        Box(Modifier.fillMaxWidth().height(ROOM.dp).padding(start = start.dp, end = end.dp), Alignment.CenterStart) {
            Column(
                Modifier.fillMaxWidth().height(64.dp).clickable(null, null, enabled = track != null) { open(track!!.from, stage.cover) },
                verticalArrangement = Arrangement.Center,
            ) {
                BasicText(
                    track?.title ?: "Nothing playing",
                    style = Body.copy(color = palette.text, fontWeight = FontWeight.SemiBold), overflow = TextOverflow.Ellipsis, maxLines = 1,
                )
                if (!track?.artist.isNullOrEmpty()) BasicText(
                    track.artist, Modifier.padding(top = 1.dp), Label.copy(color = palette.quiet), overflow = TextOverflow.Ellipsis, maxLines = 1,
                )
            }
        }
        if (more > .01f) last[0].forEachIndexed { i, it ->
            key(it.name) {
                val image = rememberSign(remember(it.from, it.sign) { Icon.createWithResource(it.from, it.sign) }, it.from to it.sign)
                Press(it.name, at(i, 1f).graphicsLayer { alpha = smooth(.4f, 1f, more) }, it.act) { image?.let { image -> sign(image, 24 * density, palette.text) } }
            }
        }
        val paused by animateFloatAsState(if (music.playing) 0f else 1f, spring(.6f, 500f))
        Press(if (music.playing) "Pause" else "Play", at(first, more), music::toggle) { play(21 * density, paused, palette.text) }
        if (music.live) Press("Next", at(TOP, more), music::next) { skip(18 * density, palette.text) }
        if (music.live) Wave(music, palette, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 24.dp).height(12.dp))
    }
}

@Composable
private fun Press(name: String, modifier: Modifier, act: () -> Unit, draw: DrawScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) .76f else 1f, spring(.42f, 700f))
    val feel = LocalFeel.current
    Canvas(
        modifier.height(PRESS.dp).semantics { contentDescription = name }
            .clickable(source, null) {
                feel.press()
                act()
            }
            .graphicsLayer { scaleX = scale; scaleY = scale },
        onDraw = draw,
    )
}

/** The part already played ripples while the music does. To save the battery it only grows. */
@Composable
private fun Wave(music: Music, palette: Palette, modifier: Modifier) {
    val height by animateFloatAsState(if (music.playing) 1f else 0f, spring(1f, 200f))
    var time by remember { mutableFloatStateOf(0f) }
    // Under the notification panel there is nothing to see of it. Out of sight there are no frames, so it waits.
    val moves = music.playing && LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(moves, Thrift.on) {
        // About thirty times a second, which is kinder to the battery.
        var last = 0L
        while (moves) {
            withFrameNanos {
                if (last != 0L) time += ((it - last) / 1e9f).coerceAtMost(.05f)
                last = it
            }
            delay(if (Thrift.on) 1000 else 25)
        }
    }
    val path = remember { Path() }
    Canvas(modifier.preferredFrameRate(30f)) {
        val moved = time
        val played = size.width * music.progress()
        fun y(x: Float) = center.y + sin(x / (4.8f * density) - moved * 3) * 2.4f * density * height
        path.rewind()
        path.moveTo(0f, y(0f))
        var x = 0f
        while (x < played) {
            x = (x + 2 * density).coerceAtMost(played)
            path.lineTo(x, y(x))
        }
        val line = 2.6f * density
        val from = if (played > density) played + 7 * density else 0f
        if (from < size.width) drawLine(palette.faint, Offset(from, center.y), Offset(size.width, center.y), line, StrokeCap.Round)
        if (played > density) drawPath(path, palette.ink, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

fun android.content.Context.askForNotices() {
    val one = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, android.content.ComponentName(this, Notices::class.java).flattenToString())
    if (!go(one)) go(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
}

private fun DrawScope.solid(path: Path, colour: Color, soft: Float) {
    drawPath(path, colour, style = Fill)
    drawPath(path, colour, style = Stroke(soft, join = StrokeJoin.Round))
}

private fun DrawScope.arrow(colour: Color, way: Int) {
    val line = size.width * LINE
    fun at(x: Float, y: Float) = center + Offset(x * way, y) * size.width
    drawLine(colour, at(-.38f, 0f), at(.38f, 0f), line, StrokeCap.Round)
    drawLine(colour, at(.1f, -.28f), at(.38f, 0f), line, StrokeCap.Round)
    drawLine(colour, at(.1f, .28f), at(.38f, 0f), line, StrokeCap.Round)
}

private fun DrawScope.sliders(colour: Color) {
    val wide = size.width
    val line = wide * LINE
    for ((y, knob) in listOf(.28f to .66f, .72f to .34f)) {
        drawLine(colour, Offset(wide * .08f, wide * y), Offset(wide * (knob - .13f), wide * y), line, StrokeCap.Round)
        drawLine(colour, Offset(wide * (knob + .13f), wide * y), Offset(wide * .92f, wide * y), line, StrokeCap.Round)
        drawCircle(colour, wide * .13f, Offset(wide * knob, wide * y), style = Stroke(line))
    }
}

private fun DrawScope.tick(colour: Color) {
    val wide = size.width
    val line = wide * LINE
    drawLine(colour, Offset(wide * .14f, wide * .54f), Offset(wide * .4f, wide * .8f), line, StrokeCap.Round)
    drawLine(colour, Offset(wide * .4f, wide * .8f), Offset(wide * .88f, wide * .22f), line, StrokeCap.Round)
}

private fun DrawScope.skip(size: Float, colour: Color) {
    val soft = size * .13f
    fun x(at: Float) = center.x + at * size
    solid(Path().apply {
        moveTo(x(-.34f), center.y - .3f * size)
        lineTo(x(.14f), center.y)
        lineTo(x(-.34f), center.y + .3f * size)
        close()
    }, colour, soft)
    drawLine(colour, Offset(x(.36f), center.y - .31f * size), Offset(x(.36f), center.y + .31f * size), soft * 1.15f, StrokeCap.Round)
}

/** Two bars at 0. At 1 they have leaned together into one triangle. */
private fun DrawScope.play(size: Float, t: Float, colour: Color) {
    val s = size * 1.3f
    fun half(left: Float, right: Float, triangleLeft: Float, triangleRight: Float) = Path().apply {
        fun tall(x: Float) = .34f * (1 - ((x + .24f) / .62f).coerceIn(0f, 1f))
        val l = lerp(left, triangleLeft, t)
        val r = lerp(right, triangleRight, t)
        moveTo(center.x + l * s, center.y - lerp(.3f, tall(triangleLeft), t) * s)
        lineTo(center.x + r * s, center.y - lerp(.3f, tall(triangleRight), t) * s)
        lineTo(center.x + r * s, center.y + lerp(.3f, tall(triangleRight), t) * s)
        lineTo(center.x + l * s, center.y + lerp(.3f, tall(triangleLeft), t) * s)
        close()
    }
    solid(half(-.22f, -.1f, -.24f, .08f), colour, s * .09f)
    solid(half(.1f, .22f, .07f, .38f), colour, s * .09f)
}
