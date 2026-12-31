package app.cautley

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The box an icon sits in, in the dock. */
const val DOCKED = 44f

/** What a tap or a long press on an app does. The rectangle is where it was on screen. */
class Taps(val open: (App, Rect) -> Unit, val hold: (App, Rect) -> Unit, val let: () -> Unit, val lift: Lift, val counting: () -> Boolean)

/**
 * Every other app, most used first. The first four rows are left empty: the dock's own icons travel up into them.
 * [searching] closes that gap while there is something typed.
 */
@Composable
fun AppList(
    apps: List<Found>,
    top: List<Top>,
    pressed: List<MutableInteractionSource>,
    typed: Boolean,
    here: Boolean,
    searching: () -> Float,
    list: LazyListState,
    stretch: Stretch,
    stage: Stage,
    palette: Palette,
    taps: Taps,
    hits: Catch,
) {
    val open = stage.motion.listOpen && here
    fun LazyListScope.rows(all: List<Hit>, from: Int) = itemsIndexed(all, key = { _, it -> it.id }) { i, it ->
        HitRow(
            it, palette, if (from + i > 0) palette.quiet else palette.text,
            Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = spring(.8f, 500f)).graphicsLayer { translationY = stage.rowShift(list.top(it.id), stretch) },
            stage, open, hits.open,
        )
    }
    LazyColumn(
        Modifier.fillMaxSize().then(if (open) Modifier else Modifier.clearAndSetSemantics {}),
        state = list,
        contentPadding = remember(stage) { stage.room() },
        userScrollEnabled = open,
        overscrollEffect = null,
    ) {
        item("top") {
            Column(Modifier.clipToBounds().layout { measurable, constraints ->
                val height = (TOP * stage.row * (1 - searching())).roundToInt().coerceAtLeast(0)
                val placeable = measurable.measure(constraints.copy(maxHeight = Constraints.Infinity))
                layout(constraints.maxWidth, height) { placeable.place(0, 0) }
            }) {
                if (open && !typed) top.forEachIndexed { i, it ->
                    Target(
                        it.app, pressed[i], Modifier.offset(MARGIN.dp), ICON.dp,
                        Modifier.fillMaxWidth().height(Dp(stage.row / stage.dp)), taps,
                    )
                }
            }
        }
        rows(hits.first, 0)
        itemsIndexed(apps, key = { _, it -> it.app.id }) { i, (app, copy) ->
            AppRow(
                app,
                palette,
                if (typed && hits.first.size + i > 0) palette.quiet else palette.text,
                Modifier
                    .animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = spring(.8f, 500f))
                    .graphicsLayer { translationY = stage.rowShift(list.top(app.id), stretch) },
                stage,
                taps,
                enabled = open,
                come = { 1 - stage.turned(list.top(app.id) + stage.row / 2) * (1 - searching()) },
                copy = copy,
            )
        }
        rows(hits.last, hits.first.size + apps.size)
    }
}

/** What stays free above a list, and below it for the search bar. */
fun Stage.room() = object : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 0.dp
    override fun calculateRightPadding(layoutDirection: LayoutDirection) = 0.dp
    override fun calculateTopPadding() = Dp((first - row / 2) / dp)
    override fun calculateBottomPadding() = Dp((size.height - keyboardTop + if (shelved) tier else 0f) / dp + 110)
}

/** Rows go out before the status bar, and under the search bar. */
fun Modifier.faded(stage: Stage, shown: () -> Float) = graphicsLayer {
    compositingStrategy = if (shown() > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}.drawWithContent {
    drawContent()
    val t = shown().coerceIn(0f, 1f)
    if (t <= 0f) return@drawWithContent
    val bar = stage.bar
    /** Nothing is left at [gone], everything is at [whole]. */
    fun fade(gone: Float, whole: Float) = withTransform({
        translate(0f, gone)
        scale(size.width, whole - gone, Offset.Zero)
    }) { drawRect(FADE, Offset.Zero, UNIT, t, blendMode = BlendMode.DstOut) }
    val top = stage.statusBar * .3f
    drawRect(Color.Black, Offset.Zero, Size(size.width, top), t, blendMode = BlendMode.DstOut)
    fade(top, stage.statusBar + 30 * stage.dp)
    val alone = stage.gathered.coerceIn(0f, 1f)
    // Without a bar, they go out at the bottom of the screen.
    val from = min(lerp(bar.center.y - stage.shelf, bar.top - 24 * stage.dp, alone), size.height - stage.navigationBar - 24 * stage.dp)
    val bottom = min(lerp(bar.bottom - stage.shelf, size.height, alone), size.height)
    fade(bottom, from)
    drawRect(Color.Black, Offset(0f, bottom), Size(size.width, size.height - bottom), t, blendMode = BlendMode.DstOut)
}

/** A straight fade has an edge you can see. This one has none. It is one unit tall, to be stretched. */
private val FADE = Brush.verticalGradient(
    *Array(9) { (it / 8f).let { x -> x to Color.Black.copy(alpha = 1 - x * x * x * (x * (6 * x - 15) + 10)) } }, startY = 0f, endY = 1f,
)
private val UNIT = Size(1f, 1f)

fun LazyListState.top(key: Any) =
    layoutInfo.visibleItemsInfo.find { it.key == key }?.let { (it.offset - layoutInfo.viewportStartOffset).toFloat() } ?: 0f

/** How far a row resting at [y] is from there: below the screen while closed, and stretched by a scroll. */
fun Stage.rowShift(y: Float, stretch: Stretch): Float {
    val place = (y + row / 2 - first) / row
    val below = size.height + 48 * dp - first - min(place, TOP.toFloat()) * row + (place - TOP).coerceAtLeast(0f) * 15 * dp
    return (1 - motion.rowOpen(place.coerceAtLeast(0f))) * below + stretched(place, stretch)
}

fun Stage.stretched(place: Float, stretch: Stretch) =
    -stretch.value * min(abs(place - 6), 9f) * .16f * row

/** How much of it is here has [come]: it makes way for work, or work for it. Its name is only there as far as it is [told]. A [copy] of it on the other side stands at the end. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppRow(
    app: App, palette: Palette, colour: Color, modifier: Modifier, stage: Stage, taps: Taps,
    enabled: Boolean = true, come: () -> Float = { 1f }, told: () -> Float = { 1f }, copy: App? = null,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val lift = taps.lift
    val scale by animateFloatAsState(if (pressed && lift.held != app.id) .96f else 1f, spring(.6f, 900f))
    val place = remember { Place() }
    Row(
        modifier
            .fillMaxWidth()
            .height(Dp(stage.row / stage.dp))
            .semantics { app.state?.let { stateDescription = it } }
            .combinedClickable(
                source,
                indication = null,
                enabled = enabled,
                hapticFeedbackEnabled = false,
                onLongClick = { taps.hold(app, place.bounds) },
                onClick = { taps.open(app, place.bounds) },
            )
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, .5f)
            }
            .padding(start = MARGIN.dp, end = MARGIN.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val art = app.list
        val drawn = remember { Animatable(if (art != null) 1f else 0f) }
        LaunchedEffect(art != null) { if (art != null) drawn.animateTo(1f, spring(.7f, 500f)) }
        val standing = rememberStanding(app)
        val count = rememberCount(app, taps.counting)
        Canvas(
            Modifier.size(ICON.dp).onGloballyPositioned { place.at = it }.graphicsLayer {
                scaleX = lift.size(app)
                scaleY = scaleX
                translationY = -lift.hop(app) * size.height
                rotationZ = lift.turn(app.id)
            },
        ) {
            val here = come()
            // Work opens out of the icon that was in its place, which goes only once it is covered.
            stand(standing, center.x, center.y, size.width, palette, if (app.work) 1f else smooth(.1f, .5f, here)) {
                if (app.work && here < 1) icon(null, art, here, center.x, center.y, it * drawn.value, palette)
                else art?.draw(this, center.x, center.y, it * drawn.value * lerp(.7f, 1f, here), palette)
            }
            count.text()?.let { bubble(it, center.x + size.width * .36f, center.y - size.width * .34f, count.grown() * smooth(.6f, 1f, here) * told(), app.tint(palette)) }
        }
        BasicText(
            app.name,
            Modifier.weight(1f).padding(start = GAP.dp).graphicsLayer {
                alpha = smooth(.45f, 1f, come()) * told()
                translationX = (alpha - 1) * 14 * stage.dp
            },
            Body.copy(color = colour),
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
        )
        if (copy == null) return@Row
        val there = remember { Place() }
        Canvas(
            Modifier
                .size(ICON.dp)
                .semantics { contentDescription = "${copy.name}, ${if (copy.work) "work" else "personal"}" }
                .combinedClickable(
                    null, null, enabled, hapticFeedbackEnabled = false,
                    onLongClick = { taps.hold(copy, there.bounds) },
                    onClick = { taps.open(copy, there.bounds) },
                )
                .onGloballyPositioned { there.at = it },
        ) { copy.list?.draw(this, center.x, center.y, size.width * .75f * lift.size(copy), palette) }
    }
}

/** What the number in its bubble is on. */
private fun App.tint(palette: Palette) = if (work) palette.work.ink else palette.ink

class Place {
    var at: LayoutCoordinates? = null
    val bounds get() = at?.takeIf { it.isAttached }?.boundsInWindow() ?: Rect.Zero
}

/** The four most used apps: a row of icons in the dock, and the first rows of the list. */
class Top(val app: App, val name: TextLayoutResult, val scale: () -> Float, val count: Counted, val standing: Standing)

/** The number in an app's bubble. The last one stays while the bubble goes. */
class Counted(val text: () -> TextLayoutResult?, val grown: () -> Float)

@Composable
private fun rememberCount(app: App?, counting: () -> Boolean): Counted {
    val now by remember(app) { derivedStateOf { if (counting()) app?.waiting ?: 0 else 0 } }
    val measurer = rememberTextMeasurer(1)
    fun text() = if (now > 0) measurer.measure(if (now > 99) "99+" else "$now", Number) else null
    val last = remember { mutableStateOf(Snapshot.withoutReadObservation(::text)) }
    val grown = remember { Animatable(if (last.value == null) 0f else 1f) }
    Each({ now }) {
        text()?.let { last.value = it }
        grown.move(if (now > 0) 1f else 0f, 420f, .5f)
    }
    return remember { Counted({ last.value }, { grown.value }) }
}

/** How an app stands, as its icon shows it: faded while it is paused, and in a ring that fills while a store brings it in. */
class Standing(held: Boolean, coming: Float?) {
    val paused = Animatable(if (held) 1f else 0f)
    val ring = Animatable(if (coming != null) 1f else 0f)
    val filled = Animatable(coming ?: 0f)

    suspend fun move(held: Boolean, coming: Float?) = coroutineScope {
        launch { paused.move(if (held) 1f else 0f) }
        if (coming != null) {
            if (ring.value == 0f) filled.snapTo(coming)
            launch { if (Thrift.on) filled.snapTo(coming) else filled.move(coming, 60f) }
            ring.move(1f)
        } else if (ring.value > 0) {
            // The last fifth is Android's own work, which it never says is done.
            if (filled.value > .79f) launch { filled.move(1f, 60f) }
            // A store may stop for a moment between two files.
            delay(800)
            ring.move(0f)
        }
    }
}

/** What is there already asks for no frame. */
private suspend fun Animatable<Float, AnimationVector1D>.move(to: Float, stiffness: Float = 300f, damping: Float = 1f) {
    if (value != to) animateTo(to, spring(damping, stiffness))
}

@Composable
private fun rememberStanding(app: App?): Standing {
    fun now() = (app?.paused == true) to app?.coming
    val standing = remember(app?.id) { Snapshot.withoutReadObservation(::now).let { (held, coming) -> Standing(held, coming) } }
    Each({ standing to now() }) { now().let { (held, coming) -> standing.move(held, coming) } }
    return standing
}

/** Draws an [icon], of which it says the size, the way its app is [standing]. */
private inline fun DrawScope.stand(standing: Standing, x: Float, y: Float, size: Float, palette: Palette, seen: Float = 1f, icon: (Float) -> Unit) {
    if (seen <= 0f) return
    val ring = standing.ring.value
    val clear = seen * lerp(1f, .35f, standing.paused.value)
    val within = size * lerp(1f, .74f, ring)
    if (clear == 1f) icon(within)
    else drawContext.canvas.withSaveLayer(Rect(Offset(x, y), size * .6f), Paint().apply { alpha = clear }) { icon(within) }
    if (ring == 0f) return
    val line = Stroke(size * .055f, cap = StrokeCap.Round)
    val half = size * .52f
    drawCircle(palette.faint, half, Offset(x, y), ring, line)
    drawArc(palette.ink, -90f, 360 * standing.filled.value, false, Offset(x - half, y - half), Size(2 * half, 2 * half), ring, line)
}

@Composable
fun rememberTop(apps: List<App>, pressed: List<MutableInteractionSource>, taps: Taps, stage: Stage): List<Top> {
    val measurer = rememberTextMeasurer()
    val scales = pressed.mapIndexed { i, source ->
        val down by source.collectIsPressedAsState()
        val app = apps.getOrNull(i)
        val to = { if (down && taps.lift.held != app?.id) .86f else 1f }
        remember { Animatable(1f) }.also { Each(to) { it.move(to(), 900f, .5f) } }
    }
    val counts = List(TOP) { rememberCount(apps.getOrNull(it), taps.counting) }
    val standings = List(TOP) { rememberStanding(apps.getOrNull(it)) }
    val width = ((stage.size.width - stage.words - MARGIN * stage.dp).roundToInt()).coerceAtLeast(0)
    return remember(apps, stage, width) {
        apps.mapIndexed { i, app ->
            val name = measurer.measure(
                app.name, Body, TextOverflow.Ellipsis, maxLines = 1,
                constraints = Constraints(maxWidth = width),
            )
            Top(app, name, { scales[i].value }, counts[i], standings[i])
        }
    }
}

/** The way of the first four rows between the dock and the list: how far each is, and where that is. */
fun Stage.topOpen(i: Int) = motion.rowOpen(i * .6f)
fun Stage.across(seat: Float, open: Float) = lerp(seat, column, smooth(.08f, .94f, open))
fun told(open: Float) = smooth(.62f, .98f, open)

/**
 * Draws [top] wherever it has got to. Inside the dock it belongs on the glass and must stay sharp;
 * outside it belongs on the sheet behind. [onGlass] says which of the two this is.
 */
@Composable
fun TopApps(
    top: List<Top>, onGlass: Boolean, latest: () -> App?, searching: () -> Float,
    list: LazyListState, stretch: Stretch, carry: Carry, lift: Lift, stage: Stage, colours: Colours,
) = Canvas(Modifier.fillMaxSize()) {
    val palette = colours.at(stage.paged)
    val scrolled = list.layoutInfo.run {
        visibleItemsInfo.firstOrNull()?.takeIf { it.index == 0 }?.let { it.offset - viewportStartOffset - beforeContentPadding } ?: -100_000
    }
    for ((i, it) in top.withIndex().sortedBy { it.value.app === carry.app }) {
        val open = stage.topOpen(i)
        val rest = stage.first + i * stage.row + scrolled.coerceAtLeast(-(stage.first + 5 * stage.row).toInt()) + stage.stretched(i.toFloat(), stretch)
        val seat = stage.seat(i) + carry.at(i, it.app)
        val still = lerp(seat.y, rest, open)
        val x = stage.across(seat.x, open) - searching() * size.width
        val near = open.coerceIn(0f, 1f)
        // The app just closed lands in its place with a bounce. The others are nudged by it.
        val back = lerp(if (it.app === latest()) 1.7f else .6f, 1f, stage.landed(i)) * stage.aside(i)
        val icon = lerp(DOCKED, ICON.toFloat(), near) * stage.dp * lerp(it.scale() * back, 1f, near) * lift.size(it.app)
        val y = still - lift.hop(it.app) * icon
        val here = 1 - stage.turned(rest)
        if (y < -stage.row) continue
        val turn = lift.turn(it.app.id)
        fun draw() = stand(it.standing, x, y, icon, palette, smooth(.1f, .5f, here)) { size -> icon(it.app.home, it.app.list, open, x, y, size * lerp(.7f, 1f, here), palette) }
        fun icon() = if (turn == 0f) draw() else rotate(turn, Offset(x, y)) { draw() }
        fun count(shown: Float) = it.count.text()?.let { text -> bubble(text, x + icon * .36f, y - icon * .34f, it.count.grown() * shown * stage.landed(i), it.app.tint(palette)) }
        val inDock = open < .45f
        if (onGlass) {
            if (inDock) clipRect(top = stage.bar.top) { icon() }
            if (inDock) count((1 - smooth(.05f, .3f, open)) * stage.aside(i))
            continue
        }
        if (!inDock) icon()
        else if (y - icon * .65f < stage.bar.top) clipRect(bottom = stage.bar.top) { icon() }
        val told = told(open) * smooth(.45f, 1f, here)
        if (told <= 0) continue
        count(told)
        val at = Offset(x + (ICON / 2 + GAP - (1 - told) * 16) * stage.dp, still - it.name.size.height / 2f)
        if (told == 1f) {
            drawText(it.name, palette.text, at)
            continue
        }
        // The name comes out from behind the icon, with a soft edge.
        val soft = 48 * stage.dp
        val edge = told * (it.name.size.width + soft)
        drawText(it.name, Brush.horizontalGradient(listOf(palette.text, palette.text.copy(alpha = 0f)), edge - soft, edge), at)
    }
}

/** How many notifications an app has, on the corner of its icon. */
private fun DrawScope.bubble(count: TextLayoutResult, x: Float, y: Float, grown: Float, colour: Color) {
    if (grown < .02f) return
    val tall = 19 * density
    val wide = max(tall, count.size.width + 11 * density)
    withTransform({
        translate(x, y)
        scale(grown, grown, Offset.Zero)
    }) {
        drawRoundRect(colour, Offset(-wide / 2, -tall / 2), Size(wide, tall), CornerRadius(tall / 2))
        drawText(count, if (colour.luminance() > .3f) Color(0xFF111114) else Color.White, Offset(-count.size.width / 2f, -count.size.height / 2f))
    }
}

/** What a finger can hit where [TopApps] draws: icons in the dock while closed, rows of the list while open. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Target(app: App, source: MutableInteractionSource, icon: Modifier, side: Dp, modifier: Modifier, taps: Taps, carry: Carry? = null) {
    val place = remember { Place() }
    Box(
        modifier
            .semantics {
                contentDescription = app.name
                app.state?.let { stateDescription = it }
            }
            .combinedClickable(
                source,
                indication = null,
                hapticFeedbackEnabled = false,
                onLongClick = { taps.hold(app, place.bounds) }.takeIf { carry == null },
                onClick = { taps.open(app, place.bounds) },
            )
            .then(if (carry == null) Modifier else Modifier.pointerInput(app) {
                // Held still, the icon opens its menu. Moved, it leaves the menu behind.
                var moved = Offset.Zero
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        moved = Offset.Zero
                        taps.hold(app, place.bounds)
                    },
                    onDragEnd = carry::drop,
                    onDragCancel = carry::drop,
                ) { change, by ->
                    change.consume()
                    moved += by
                    if (carry.app === app) carry.move(by)
                    else if (moved.getDistance() > 10.dp.toPx()) {
                        taps.let()
                        carry.lift(app)
                        carry.move(moved)
                    }
                }
            }.semantics { onLongClick { taps.hold(app, place.bounds); true } }),
        Alignment.CenterStart,
    ) { Box(icon.size(side).onGloballyPositioned { place.at = it }) }
}

@Composable
fun DockTargets(top: List<Top>, pressed: List<MutableInteractionSource>, stage: Stage, taps: Taps, carry: Carry) = top.forEachIndexed { i, it ->
    val half = stage.touch / 2
    Target(
        it.app, pressed[i], Modifier.offset(Dp(half / stage.dp - DOCKED / 2)), DOCKED.dp,
        Modifier
            .offset { IntOffset((stage.slot(i) - half).roundToInt(), (stage.dockY - half).roundToInt()) }
            .size(Dp(stage.touch / stage.dp)),
        taps,
        carry,
    )
}
