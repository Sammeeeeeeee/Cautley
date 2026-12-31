package app.cautley

import kotlin.math.roundToInt
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** What is likely to be done next, above the search bar. While somebody looks, nothing in it moves by itself. */
@Composable
fun Shelf(errands: () -> List<Errand>, apps: Apps, typed: Boolean, stage: Stage, palette: Palette, lift: Lift, start: (Errand, Rect) -> Unit, hold: (Errand, Rect) -> Unit) {
    val motion = stage.motion
    var shown by remember { mutableStateOf(errands()) }
    val scroll = rememberScrollState()
    Each({ Triple(errands(), motion.listOpen, apps.leaving) }) {
        if (motion.listOpen && shown.isNotEmpty()) {
            shown = shown.filterNot { it.id != apps.leaving && apps.away(it) }
            return@Each
        }
        shown = errands()
        scroll.scrollTo(0)
    }
    val there = shown.isNotEmpty() && !typed
    val stocked = animateFloatAsState(if (there) 1f else 0f, spring(.85f, 420f))
    val widths = remember { mutableStateMapOf<String, Float>() }
    val grown = shown.map { key(it.id) { grown(1f, it.id == apps.leaving) } }
    SideEffect {
        stage.lined = {
            var x = stage.side - scroll.value
            shown.mapIndexed { i, it ->
                val wide = widths[it.id] ?: 0f
                stage.pane(x, wide, grown[i].value, lift.up(it.id)).also { x += (wide + BETWEEN * stage.dp) * grown[i].value }
            }
        }
    }
    SideEffect {
        stage.shelved = shown.isNotEmpty()
        stage.stocked = stocked::value
    }
    val open by remember { derivedStateOf { stage.shelf > .01f * stage.tier } }
    if (!open) return
    Row(
        Modifier
            .graphicsLayer {
                translationY = stage.shelfY - size.height / 2
                alpha = smooth(.4f, 1f, stage.shelf / stage.tier)
            }
            .fillMaxWidth()
            .height(Dp(stage.chip / stage.dp))
            .draggable(
                rememberDraggableState { motion.drag(-it / stage.travel) }, Orientation.Vertical, enabled = motion.listOpen,
                onDragStarted = { motion.grab() }, onDragStopped = { motion.settle(-it / stage.travel) },
            )
            .horizontalScroll(scroll, enabled = motion.listOpen && there)
            .padding(horizontal = Dp(stage.side / stage.dp)),
    ) {
        shown.forEachIndexed { i, it ->
            key(it.id) { Pill(it, it.app?.list, stage, palette, motion.listOpen && there, lift, grown[i]::value, Modifier.room(grown[i]::value).padding(end = BETWEEN.dp).onSizeChanged { size -> widths[it.id] = size.width.toFloat() }, start, hold) }
        }
    }
}

/** How much of a pill is there. It grows out of nothing, and shrinks into that when it is [leaving]. */
@Composable
private fun grown(from: Float, leaving: Boolean) = remember { Animatable(from) }.also { LaunchedEffect(it, leaving) { if (leaving) it.animateTo(0f, spring(1f, 500f)) else it.animateTo(1f, spring(.7f, 380f)) } }

/** Takes up only as much room as there is of it, so that the others close up. */
private fun Modifier.room(grown: () -> Float) = layout { what, room ->
    val it = what.measure(room)
    layout((it.width * grown()).roundToInt().coerceAtLeast(0), it.height) { it.place(0, 0) }
}

/** The glass of a pill, in a row with its middle at 0. The one that is held jumps [up]. */
private fun Stage.pane(left: Float, width: Float, grown: Float, up: Float) = Rect(Offset(left + width * (1 - grown) / 2, -chip / 2), Size(width * grown, chip)).inflate(JUMP * dp * up).translate(0f, -JUMP * dp * up)

/** How much bigger a pill gets on each side when it is held, and how much higher. */
private const val JUMP = 4

private const val BETWEEN = 8

/** What is likeliest, above the dock, as far as there is room. */
@Composable
fun Hints(errands: () -> List<Errand>, leaving: () -> String?, stage: Stage, palette: Palette, lift: Lift, start: (Errand, Rect) -> Unit, hold: (Errand, Rect) -> Unit) {
    val now = errands()
    val up = animateFloatAsState(if (now.isEmpty()) 0f else 1f, spring(.7f, 380f))
    // They keep what they said until they have gone.
    var last by remember { mutableStateOf(now) }
    SideEffect {
        if (now.isNotEmpty()) last = now
        stage.hints = now.isNotEmpty()
        stage.hinted = up::value
    }
    val there by remember { derivedStateOf { stage.above > .01f } }
    val all = now.ifEmpty { last }
    // Nobody can tap what they cannot see.
    if (all.isEmpty() || !there) return
    // Whatever joins the others grows out of nothing. The first ones come up together.
    val first = remember { all.map(Errand::id) }
    val grown = all.map { key(it.id) { grown(if (it.id in first) 1f else 0f, it.id == leaving()) } }
    Layout(
        { all.forEachIndexed { i, it -> key(it.id) { Pill(it, it.app?.home, stage, palette, now.isNotEmpty() && !stage.motion.listOpen, lift, grown[i]::value, Modifier, start, hold) } } },
        Modifier.padding(start = Dp(stage.side / stage.dp)).graphicsLayer {
            transformOrigin = TransformOrigin(0f, .5f)
            translationY = stage.hintY - size.height / 2
            alpha = if (stage.posing) 0f else smooth(.3f, .9f, stage.above)
            lerp(.7f, 1f, stage.above).let { scaleX = it; scaleY = it }
        },
    ) { pills, _ ->
        val most = stage.dockWide.roundToInt()
        val each = pills.map { it.measure(Constraints(maxWidth = most)) }
        val from = each.runningFold(0f) { x, it -> x + it.width + BETWEEN * stage.dp }
        val whole = each.indices.takeWhile { from[it] + each[it].width <= most }
        fun left(i: Int) = (0 until i).fold(0f) { x, it -> x + (each[it].width + BETWEEN * stage.dp) * (grown.getOrNull(it)?.value ?: 1f) }
        stage.stood = { whole.map { stage.pane(left(it), each[it].width.toFloat(), grown.getOrNull(it)?.value ?: 1f, all.getOrNull(it)?.id?.let(lift::up) ?: 0f) } }
        layout(most, each.maxOf { it.height }) { for (i in whole) each[i].placeWithLayer(0, 0) { translationX = left(i) } }
    }
}

@Composable
private fun Pill(it: Errand, art: Art?, stage: Stage, palette: Palette, able: Boolean, lift: Lift, grown: () -> Float, modifier: Modifier, start: (Errand, Rect) -> Unit, hold: (Errand, Rect) -> Unit) {
    val feel = LocalFeel.current
    val touch = remember { MutableInteractionSource() }
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val sign = rememberSign(it.icon, it.id)
    fun bounds() = place[0]?.takeIf(LayoutCoordinates::isAttached)?.boundsInRoot() ?: Rect.Zero
    Row(
        modifier
            .onGloballyPositioned { place[0] = it }
            .combinedClickable(touch, null, able, role = Role.Button, onLongClick = { hold(it, bounds()) }, hapticFeedbackEnabled = false) {
                feel.press()
                start(it, bounds())
            }
            .graphicsLayer {
                val up = lift.up(it.id)
                val there = grown()
                alpha = there.coerceIn(0f, 1f)
                scaleX = there * (1 + .06f * up)
                scaleY = scaleX
                translationY = -JUMP * stage.dp * up
            }
            .height(Dp(stage.chip / stage.dp))
            .padding(start = 10.dp, end = 16.dp)
            .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(it.name, it.app?.name).joinToString() },
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(24.dp).graphicsLayer { rotationZ = lift.turn(it.id) }) {
            if (it.app == null) camera(palette) else if (it.icon == null) art?.draw(this, center.x, center.y, size.width, palette) else sign?.let { sign(it, 20 * density, palette.text) }
        }
        BasicText(it.name, Modifier.widthIn(max = 200.dp), Label.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = 1)
    }
}

/** A camera for moving pictures. */
private fun DrawScope.camera(palette: Palette) {
    val pen = Stroke(1.8f * density, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    fun at(x: Float, y: Float) = center + Offset(x, y) * density
    drawRoundRect(palette.text, at(-9f, -5.5f), Size(12 * density, 11 * density), CornerRadius(3 * density), pen)
    drawPath(Path().apply {
        at(3f, -1.5f).let { moveTo(it.x, it.y) }
        at(9f, -5f).let { lineTo(it.x, it.y) }
        at(9f, 5f).let { lineTo(it.x, it.y) }
        at(3f, 1.5f).let { lineTo(it.x, it.y) }
    }, palette.text, style = pen)
}
