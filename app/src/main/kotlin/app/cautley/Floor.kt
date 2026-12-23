package app.cautley

import android.content.Intent
import android.provider.Settings
import android.view.HapticFeedbackConstants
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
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
import kotlin.math.roundToInt
import kotlin.math.sin

private const val EDGE = 12

/**
 * The dock's upper floor. Everything on it comes in from the right, one after another:
 * whatever is playing, then other apps' widgets, then a place to add one.
 */
@Composable
fun Floor(
    pager: PagerState, music: Music, widgets: Widgets, ids: List<Int>, stage: Stage, palette: Palette,
    open: (String, Rect) -> Unit, add: () -> Unit, closed: () -> Unit,
) {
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
                .height(260.dp)
                .graphicsLayer {
                    shape = Upper(stage.rise, stage.round)
                    clip = true
                    translationX = (1 - motion.card).coerceAtLeast(0f) * 60 * stage.dp
                    alpha = smooth(.3f, .9f, motion.card)
                }
                .nestedScroll(back),
        ) {
            HorizontalPager(
                pager, Modifier.fillMaxSize(), userScrollEnabled = motion.cardOpen, verticalAlignment = Alignment.Top,
                key = { ids.getOrNull(it - 1) ?: -it },
            ) { page ->
                when (page) {
                    0 -> Playing(music, stage, palette, open)
                    ids.size + 1 -> Box(
                        Modifier.fillMaxWidth().height(ROOM.dp).clickable(null, null, onClick = add), Alignment.Center,
                    ) { BasicText("Add a widget", style = Body.copy(color = palette.text)) }
                    else -> key(ids[page - 1], palette) {
                        val id = ids[page - 1]
                        AndroidView(
                            { widgets.view(id, wide / stage.dp - 2 * EDGE, palette) },
                            Modifier.padding(start = EDGE.dp, end = EDGE.dp, top = EDGE.dp).fillMaxWidth()
                                .height(widgets.tall(id).dp).clip(RoundedCornerShape((38 - EDGE).dp)),
                        )
                    }
                }
            }
        }
    }
    Chevron(pager, music, stage, palette)
}

/** How tall each page needs the floor to be, in dp. */
fun Widgets.floor(page: Int, ids: List<Int>) = if (page - 1 in ids.indices) tall(ids[page - 1]) + EDGE else ROOM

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
    val here = (1 - smooth(0f, .2f, motion.open)) * lerp(.6f, 1f, stage.landed(TOP))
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

    val scrolled = (pager.currentPage + pager.currentPageOffsetFraction) * stage.dockWide * t
    if (cover == null || t == 0f && !loud || scrolled >= stage.dockWide) return@Canvas
    val home = Offset((this.size.width - stage.dockWide) / 2 + 44 * dp, stage.glass.top + ROOM / 2 * dp)
    val at = lerp(seat, home, smooth(0f, 1f, t)) - Offset(scrolled, 0f)
    val side = lerp(if (loud) 32f else 0f, 54f, t) * dp * here
    if (side < 1) return@Canvas
    val shape = Path().apply { addRoundRect(RoundRect(Rect(at, side / 2), CornerRadius(side * .3f))) }
    clipPath(shape) { translate(at.x - side / 2, at.y - side / 2) { cover(cover.image, Size(side, side)) } }
}

@Composable
private fun Playing(music: Music, stage: Stage, palette: Palette, open: (String, Rect) -> Unit) {
    val context = LocalContext.current
    val track = music.track
    if (!music.allowed) return Box(
        Modifier.fillMaxWidth().height(ROOM.dp).clickable(null, null) { context.askForNotices() }, Alignment.Center,
    ) { BasicText("Show what is playing", style = Body.copy(color = palette.text)) }
    Box(Modifier.fillMaxWidth().height(ROOM.dp)) {
        Row(Modifier.fillMaxSize().padding(start = if (track == null || music.cover == null) 24.dp else 87.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).height(64.dp).clickable(null, null, enabled = track != null) {
                    val left = (stage.size.width - stage.dockWide) / 2
                    open(track!!.from, Rect(Offset(left + 44 * stage.dp, stage.glass.top + 43 * stage.dp), 27 * stage.dp))
                },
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
            val wide = Dp(stage.pitch * .8f / stage.dp)
            val paused by animateFloatAsState(if (music.playing) 0f else 1f, spring(.6f, 500f))
            Press(if (music.playing) "Pause" else "Play", wide, music::toggle) { play(21 * density, paused, palette.text) }
            if (music.live) Press("Next", wide, music::next) { skip(18 * density, palette.text) }
        }
        if (music.live) Wave(music, palette, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 24.dp).height(12.dp))
    }
}

@Composable
private fun Press(name: String, wide: Dp, act: () -> Unit, draw: DrawScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) .76f else 1f, spring(.42f, 700f))
    val view = LocalView.current
    Canvas(
        Modifier.size(wide, 56.dp).semantics { contentDescription = name }
            .clickable(source, null) {
                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                act()
            }
            .graphicsLayer { scaleX = scale; scaleY = scale },
        onDraw = draw,
    )
}

/** The part already played ripples while the music does. */
@Composable
private fun Wave(music: Music, palette: Palette, modifier: Modifier) {
    val height by animateFloatAsState(if (music.playing) 1f else 0f, spring(1f, 200f))
    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(music.playing) {
        // About thirty times a second, which is kinder to the battery. Out of sight there are no frames, so it waits.
        var last = 0L
        while (music.playing) {
            withFrameNanos {
                if (last != 0L) time += ((it - last) / 1e9f).coerceAtMost(.05f)
                last = it
            }
            delay(25)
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
