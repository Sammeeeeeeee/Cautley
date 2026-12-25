package app.cautley

import android.app.UiModeManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Picture as Recording
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill as DrawnFill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** While the model in Settings has its place, the home screen is only kept in [layer], for the model to show. */
fun Modifier.modelled(layer: GraphicsLayer, away: () -> Boolean) = drawWithContent {
    if (!away()) return@drawWithContent drawContent()
    // Glass takes the place of what is under it. On its own ground that must stay inside the model.
    layer.compositingStrategy = CompositingStrategy.Offscreen
    layer.record { this@drawWithContent.drawContent() }
}

/** What the model shows, small, over [ground] where the phone's own wallpaper would be, and without what is only the person's to see. */
fun GraphicsLayer.photo(ground: Color, stage: Stage): Bitmap {
    // The layers in it hear of this at once. Otherwise that takes a frame.
    fun pose(on: Boolean) {
        stage.posing = on
        Snapshot.sendApplyNotifications()
    }
    pose(true)
    return try { photo(ground) } finally { pose(false) }
}

private fun GraphicsLayer.photo(ground: Color): Bitmap {
    val wide = 360
    val tall = size.height * wide / size.width
    // Android only draws layers within layers straight onto the graphics chip. A recording would lose them.
    val picture = object : Recording() {
        override fun getWidth() = wide
        override fun getHeight() = tall
        override fun requiresHardwareAcceleration() = true
        override fun draw(canvas: android.graphics.Canvas) = CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(canvas), Size(wide.toFloat(), tall.toFloat())) {
            drawRect(ground)
            scale(wide / this@photo.size.width.toFloat(), Offset.Zero) { drawLayer(this@photo) }
        }
    }
    return Bitmap.createBitmap(picture, wide, tall, Bitmap.Config.HARDWARE).copy(Bitmap.Config.ARGB_8888, false)
}

/** Something on the home screen that can be changed. */
class Part(val name: String, val remove: (() -> Unit)? = null, val go: () -> Unit)

/**
 * The home screen itself, only smaller: what changes there changes here. It starts as big as the screen and steps back to its place.
 * Lines lead from its parts to their names.
 */
@Composable
fun Model(stage: Stage, palette: Palette, home: GraphicsLayer, picture: Picture?, night: Boolean, modifier: Modifier, looks: Part, wallpaper: Part, clock: Part, icons: Part) {
    val motion = stage.motion
    val feel = LocalFeel.current
    val whole = stage.size
    if (whole.height == 0f) return
    val dp = stage.dp
    val tall = min(whole.height * .275f, 340 * dp)
    val small = tall / whole.height
    val corner = LocalView.current.let { view ->
        remember(view) { view.rootWindowInsets?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f }
    }
    var at by remember { mutableStateOf(Offset.Zero) }
    val edge = whole.width * small

    // Each name stands beside its part, but never on another name.
    val need = with(LocalDensity.current) { Body.fontSize.toPx() * 1.4f }.coerceAtLeast(48 * dp)
    val time = stage.clock
    val dock = stage.dockY * small
    val top = need / 2
    // Whether there is room for the wallpaper over it.
    val low = time.center.y * small > top + 2 * need
    val clockY = min(max(time.center.y * small, top + need), dock - need)
    val wallY = if (low) min(max(tall * .17f, top + need), clockY - need) else (clockY + dock) / 2
    val spots = listOf(
        // All of it, so from the edge.
        Lead(looks, Offset(edge, top), top),
        Lead(wallpaper, Offset(edge * .84f, if (low) min(tall * .17f, wallY) else wallY), wallY),
        Lead(clock, Offset(min(time.right * small, edge - 12 * dp), time.center.y * small), clockY),
        Lead(icons, Offset((whole.width + stage.dockWide) / 2 * small, dock), dock),
    )
    val taps = remember { List(4) { MutableInteractionSource() } }
    val pressed = taps.map { it.collectIsPressedAsState().value }
    var under by remember { mutableStateOf<Int?>(null) }
    val swell = List(4) { animateFloatAsState(if (pressed[it] || under == it) 1f else 0f, spring(.45f, 700f)) }
    fun Offset.part() = when {
        y / small > stage.glass.top - 12 * dp -> 3
        time.inflate(16 * dp).contains(this / small) -> 2
        else -> 1
    }

    Box(modifier.fillMaxWidth().height((tall / dp).dp)) {
        spots.forEachIndexed { i, spot ->
            Column(
                Modifier.padding(start = ((edge / dp) + REACH + 10).dp, end = if (spot.part.remove != null) 40.dp else 0.dp)
                    .offset { IntOffset(0, (spot.y - need / 2).roundToInt()) }.height((need / dp).dp).fillMaxWidth()
                    .graphicsLayer {
                        val t = drawn(i, stage)
                        alpha = t
                        translationX = (1 - t) * 24 * dp + swell[i].value * 5 * dp
                    }
                    .clickable(taps[i], null, role = Role.Button) {
                        feel.press()
                        spot.part.go()
                    },
                Arrangement.Center,
            ) {
                BasicText(spot.part.name, style = Body.copy(color = palette.text, fontWeight = FontWeight.SemiBold), maxLines = 1)
            }
            if (spot.part.remove != null) Canvas(
                Modifier.align(Alignment.TopEnd).offset { IntOffset((14 * dp).roundToInt(), (spot.y - 24 * dp).roundToInt()) }.size(48.dp)
                    .graphicsLayer { alpha = drawn(i, stage) }
                    .semantics { contentDescription = "Remove dark wallpaper" }.clickable(null, null, onClick = spot.part.remove),
            ) { cross(palette.quiet) }
        }
        Canvas(
            Modifier.size((edge / dp).dp, (tall / dp).dp)
                .onGloballyPositioned { at = it.positionInRoot() }
                .pointerInput(spots.map { it.y }) {
                    detectTapGestures(onPress = {
                        under = it.part()
                        tryAwaitRelease()
                        under = null
                    }) {
                        feel.press()
                        spots[it.part()].part.go()
                    }
                },
        ) {
            val t = motion.settings
            val scale = lerp(1f, small, t)
            val from = Offset(-at.x, -at.y) * (1 - t)
            val round = lerp(corner, 26 * dp, t.coerceIn(0f, 1f))
            val frame = RoundRect(Rect(from, whole * scale), CornerRadius(round))
            clipPath(Path().apply { addRoundRect(frame) }) {
                // The phone's own wallpaper shows through the home screen, but not through this page.
                if (picture?.sharp == null) drawRect(picture.plain(night), from, whole * scale, smooth(0f, .6f, t))
                withTransform({
                    translate(from.x, from.y)
                    scale(scale, scale, Offset.Zero)
                }) { drawLayer(home) }
            }
            val rim = 3 * dp
            val outer = RoundRect(Rect(from, whole * scale).inflate(rim / 2 * t), CornerRadius(round + rim / 2))
            drawPath(Path().apply { addRoundRect(outer) }, lerp(palette.ground, palette.text, .16f), smooth(0f, .5f, t), Stroke(rim))
            spots.forEachIndexed { i, spot -> lead(spot, edge, dp, drawn(i, stage), swell[i].value, palette) }
        }
    }
}

private class Lead(val part: Part, val from: Offset, val y: Float)

/** How far a line reaches out from the model. */
private const val REACH = 22

private fun drawn(i: Int, stage: Stage) = smooth(.7f + i * .045f, .86f + i * .045f, stage.motion.settings)

/** From a part of the model to its name. */
private fun DrawScope.lead(spot: Lead, edge: Float, dp: Float, drawn: Float, swell: Float, palette: Palette) {
    if (drawn <= 0) return
    val end = Offset(edge + REACH * dp, spot.y)
    val path = Path().apply {
        moveTo(spot.from.x, spot.from.y)
        val turn = edge + 5 * dp
        if (spot.from.y == spot.y) lineTo(end.x, end.y) else {
            lineTo(turn - 8 * dp, spot.from.y)
            cubicTo(turn, spot.from.y, turn, end.y, turn + 8 * dp, end.y)
            lineTo(end.x, end.y)
        }
    }
    val shown = lerp(spot.from.x, end.x, drawn)
    clipRect(-9e3f, -9e3f, shown, 9e3f) {
        drawPath(path, palette.ground, style = Stroke(4.5f * dp, cap = StrokeCap.Round))
        drawPath(path, palette.ink, style = Stroke((1.6f + swell * .8f) * dp, cap = StrokeCap.Round))
    }
    val r = (3.6f + swell * 2.6f) * dp * drawn
    drawCircle(palette.ground, r + 1.6f * dp, spot.from)
    drawCircle(palette.ink, r, spot.from)
}

/** What stands in for a wallpaper nobody may read: its colour, on light or dark. */
fun Picture?.plain(night: Boolean): Color {
    val ground = if (this?.dark ?: night) Color(0xFF17171B) else Color(0xFFDFE1EA)
    return if (this == null) ground else lerp(ground, accent, .35f)
}

/** Android keeps this for each app, and everything in the app follows, widgets too. [Auto] goes with the phone. */
enum class Shade(private val mode: Int) {
    Auto(UiModeManager.MODE_NIGHT_AUTO), Light(UiModeManager.MODE_NIGHT_NO), Dark(UiModeManager.MODE_NIGHT_YES);

    fun fall(context: Context) = context.getSystemService(UiModeManager::class.java).setApplicationNightMode(mode)
}

/** The sun, the moon, and between them whichever the phone goes by. */
@Composable
fun Daylight(shade: Shade, palette: Palette, choose: (Shade) -> Unit) {
    val feel = LocalFeel.current
    val all = listOf(Shade.Light, Shade.Auto, Shade.Dark)
    val at by animateFloatAsState(all.indexOf(shade).toFloat(), spring(.68f, 380f))
    fun ink(i: Int) = lerp(palette.over, palette.quiet, abs(at - i).coerceIn(0f, 1f))
    Row(
        Modifier.height(48.dp).drawBehind {
            val r = center.y - 4 * density
            val x = (24 + at * 54) * density
            // It stretches on the way across, and around the word.
            val stretch = (abs(sin(at * PI.toFloat())) * 8 + (1 - abs(at - 1)).coerceAtLeast(0f) * 12) * density
            drawRoundRect(palette.text.copy(alpha = .07f), cornerRadius = CornerRadius(center.y))
            drawRoundRect(palette.ink, Offset(x - r - stretch / 2, center.y - r), Size(2 * r + stretch, 2 * r), CornerRadius(r))
        },
    ) {
        all.forEachIndexed { i, it ->
            Box(
                Modifier.size(if (it == Shade.Auto) 60.dp else 48.dp, 48.dp).semantics { contentDescription = it.name }.selectable(shade == it, null, null, role = Role.RadioButton) {
                    if (shade != it) feel.step()
                    choose(it)
                },
                Alignment.Center,
            ) {
                if (it == Shade.Auto) BasicText("Auto", style = Label.copy(fontWeight = FontWeight.SemiBold, fontSize = with(LocalDensity.current) { 15.dp.toSp() }), maxLines = 1, softWrap = false, color = { ink(i) })
                else Canvas(Modifier.size(48.dp)) { if (it == Shade.Light) rotate(at * 90) { sun(center, 10 * density, ink(i)) } else moon(center, 8.5f * density, ink(i)) }
            }
        }
    }
}

/** Leads back out of a room. */
fun Modifier.back(back: () -> Unit) = semantics { contentDescription = "Back" }.clickable(null, null, role = Role.Button, onClick = back)

fun DrawScope.arrow(colour: Color) {
    val r = 8 * density
    val line = 2.1f * density
    drawLine(colour, center + Offset(-r, 0f), center + Offset(r, 0f), line, StrokeCap.Round)
    drawLine(colour, center + Offset(-r, 0f), center + Offset(-r * .15f, -r * .85f), line, StrokeCap.Round)
    drawLine(colour, center + Offset(-r, 0f), center + Offset(-r * .15f, r * .85f), line, StrokeCap.Round)
}

fun DrawScope.cross(colour: Color, reach: Float = .13f) {
    val r = size.width * reach
    drawLine(colour, center + Offset(-r, -r), center + Offset(r, r), 2 * density, StrokeCap.Round)
    drawLine(colour, center + Offset(-r, r), center + Offset(r, -r), 2 * density, StrokeCap.Round)
}

fun DrawScope.tick(colour: Color, t: Float = 1f) {
    val r = 7 * density
    val low = center + Offset(-r * .25f, r * .7f)
    val line = 2.2f * density
    drawLine(colour, center + Offset(-r, 0f), lerp(center + Offset(-r, 0f), low, (t * 3).coerceAtMost(1f)), line, StrokeCap.Round)
    if (t > .33f) drawLine(colour, low, lerp(low, center + Offset(r, -r * .7f), (t - .33f) / .67f), line, StrokeCap.Round)
}

private fun lerp(from: Offset, to: Offset, t: Float) = from + (to - from) * t

private fun DrawScope.sun(at: Offset, r: Float, colour: Color) {
    drawCircle(colour, r * .48f, at)
    for (i in 0 until 8) {
        val way = (i * PI / 4).let { Offset(cos(it).toFloat(), sin(it).toFloat()) }
        drawLine(colour, at + way * (r * .78f), at + way * (r * 1.02f), r * .19f, StrokeCap.Round)
    }
}

private fun DrawScope.moon(at: Offset, r: Float, colour: Color) = drawPath(
    Path.combine(
        PathOperation.Difference,
        Path().apply { addOval(Rect(at, r)) },
        Path().apply { addOval(Rect(at + Offset(r * .62f, -r * .42f), r * .86f)) },
    ),
    colour,
)

val DrawScope.pen get() = 1.9f * density

/** A day of the calendar, which fills in. */
fun DrawScope.diary(colour: Color, t: Float) {
    val r = 8.5f * density
    drawRoundRect(colour, center - Offset(r, r * .88f), Size(2 * r, 1.94f * r), CornerRadius(r * .44f), Stroke(pen))
    drawLine(colour, center + Offset(-r, -r * .3f), center + Offset(r, -r * .3f), pen)
    for (x in listOf(-.45f, .45f)) drawLine(colour, center + Offset(r * x, -r * 1.2f), center + Offset(r * x, -r * .8f), pen, StrokeCap.Round)
    val side = r * .62f * t.coerceAtLeast(0f)
    drawRoundRect(colour, center + Offset(r * .32f - side / 2, r * .38f - side / 2), Size(side, side), CornerRadius(side * .3f))
}

/** An alarm clock, which rings. */
fun DrawScope.alarm(colour: Color, t: Float) = rotate(sin(t * 5 * PI.toFloat()) * 16 * (1 - t)) {
    val r = 7.4f * density
    val at = center + Offset(0f, r * .12f)
    drawCircle(colour, r, at, style = Stroke(pen))
    drawLine(colour, at, at + Offset(0f, -r * .52f), pen, StrokeCap.Round)
    drawLine(colour, at, at + Offset(r * .4f, r * .24f), pen, StrokeCap.Round)
    for (way in listOf(-1, 1)) drawLine(colour, at + Offset(way * r * 1.2f, -r * .78f), at + Offset(way * r * .74f, -r * 1.2f), pen, StrokeCap.Round)
}

/** Something to do, which gets done. */
fun DrawScope.ticked(colour: Color, t: Float) {
    val r = 8 * density
    drawCircle(colour, r, style = Stroke(pen))
    if (t > 0) scale(.62f) { tick(colour, t) }
}

/** Something on its way, which arrives. */
fun DrawScope.underway(colour: Color, t: Float) {
    val r = 8.5f * density
    val at = center + Offset(lerp(-r * .45f, r * .35f, t), 0f)
    val dot = r * .42f
    drawLine(colour, center - Offset(r, 0f), at - Offset(dot * 1.5f, 0f), pen, StrokeCap.Round)
    drawLine(colour, at + Offset(dot * 1.5f, 0f), center + Offset(r, 0f), pen, StrokeCap.Round, alpha = .4f)
    drawCircle(colour, dot, at)
}

/** A heart, which fills and beats once. */
fun DrawScope.heart(colour: Color, t: Float) {
    val r = 8 * density * (1 + .16f * sin(t * PI.toFloat()))
    fun x(at: Float) = center.x + at * r
    fun y(at: Float) = center.y + at * r
    val shape = Path().apply {
        moveTo(x(0f), y(.92f))
        cubicTo(x(-1.5f), y(-.05f), x(-.95f), y(-1.15f), x(0f), y(-.42f))
        cubicTo(x(.95f), y(-1.15f), x(1.5f), y(-.05f), x(0f), y(.92f))
        close()
    }
    drawPath(shape, colour, alpha = t.coerceIn(0f, 1f))
    drawPath(shape, colour, style = Stroke(pen, join = StrokeJoin.Round))
}

/** An icon with a number on it. */
fun DrawScope.bubble(colour: Color, t: Float) {
    val r = 8 * density
    val at = center + Offset(r * .72f, -r * .72f)
    val gone = Path().apply { addOval(Rect(at, lerp(r * .3f, r * .72f, t))) }
    val square = Path().apply { addRoundRect(RoundRect(Rect(center, r), CornerRadius(r * .62f))) }
    clipPath(gone, ClipOp.Difference) { drawPath(square, colour, style = Stroke(pen)) }
    drawCircle(colour, lerp(r * .22f, r * .46f, t).coerceAtLeast(0f), at)
}

/** The music's own bars, which jump. */
fun DrawScope.bars(colour: Color, t: Float) {
    val r = 8 * density
    for (i in 0..3) {
        val high = r * lerp(.24f, listOf(.6f, 1f, .72f, .42f)[i], t) * (1 + .5f * sin(t * PI.toFloat() * (3 + i)) * (1 - t))
        val x = center.x + (i - 1.5f) * r * .6f
        drawLine(colour, Offset(x, center.y - high), Offset(x, center.y + high), pen * 1.25f, StrokeCap.Round)
    }
}

/** Something coming in and something going out, which change places. */
fun DrawScope.exchange(colour: Color, t: Float) {
    val r = 8 * density
    for (way in listOf(-1, 1)) rotate(if (way < 0) 180f else 0f) {
        val y = center.y - r * .42f
        val tip = center.x + r * lerp(.55f, 1f, t)
        drawLine(colour, Offset(tip - 1.7f * r, y), Offset(tip, y), pen, StrokeCap.Round)
        for (up in listOf(-1, 1)) drawLine(colour, Offset(tip - r * .42f, y + up * r * .42f), Offset(tip, y), pen, StrokeCap.Round)
    }
}

/** A star, which spins and fills. */
fun DrawScope.star(colour: Color, t: Float) = rotate(72 * t) {
    val r = 8.6f * density
    val shape = Path().apply {
        for (i in 0 until 10) {
            val at = center + Offset(sin(i * PI.toFloat() / 5), -cos(i * PI.toFloat() / 5)) * if (i % 2 == 0) r else r * .5f
            if (i == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y)
        }
        close()
    }
    drawPath(shape, colour, alpha = t.coerceIn(0f, 1f))
    drawPath(shape, colour, style = Stroke(pen, join = StrokeJoin.Round))
}

/** One sheet over another, which come apart. */
fun DrawScope.layers(colour: Color, t: Float) {
    val r = 7 * density
    val off = Offset(r, -r) * (.18f + .2f * t)
    fun sheet(at: Offset, style: DrawStyle, alpha: Float = 1f) = drawRoundRect(colour, center + at - Offset(r, r) * .68f, Size(r, r) * 1.36f, CornerRadius(r * .4f), style, alpha)
    sheet(off, Stroke(pen))
    drawRoundRect(Color.White, center - off - Offset(r, r) * .68f - Offset(pen, pen), Size(r * 1.36f + 2 * pen, r * 1.36f + 2 * pen), CornerRadius(r * .4f + pen))
    sheet(-off, Stroke(pen))
    sheet(-off, DrawnFill, t.coerceIn(0f, 1f))
}

/** The sun on the horizon, which comes up. */
fun DrawScope.sunset(colour: Color, t: Float) {
    val ground = center.y + 4 * density
    val at = Offset(center.x, ground + 1.5f * density * (1 - t))
    val r = 4.6f * density
    drawLine(colour, Offset(center.x - 9 * density, ground), Offset(center.x + 9 * density, ground), pen, StrokeCap.Round)
    clipRect(bottom = ground) {
        drawCircle(colour, r, at, t.coerceIn(0f, 1f))
        drawCircle(colour, r, at, style = Stroke(pen))
        for (i in 1..3) Offset(-cos(i * PI.toFloat() / 4), -sin(i * PI.toFloat() / 4)).let { drawLine(colour, at + it * (r + 3 * density), at + it * (r + (4 + 1.5f * t) * density), pen, StrokeCap.Round) }
    }
}
