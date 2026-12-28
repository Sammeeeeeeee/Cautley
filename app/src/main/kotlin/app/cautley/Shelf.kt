package app.cautley

import kotlin.math.roundToInt
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.Layout
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.mutableStateListOf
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
fun Shelf(errands: () -> List<Errand>, typed: Boolean, stage: Stage, palette: Palette, start: (Errand, Rect) -> Unit) {
    val motion = stage.motion
    var shown by remember { mutableStateOf(errands()) }
    val scroll = rememberScrollState()
    Each({ errands() to motion.listOpen }) {
        if (motion.listOpen && shown.isNotEmpty()) return@Each
        shown = errands()
        scroll.scrollTo(0)
    }
    val there = shown.isNotEmpty() && !typed
    val stocked = animateFloatAsState(if (there) 1f else 0f, spring(.85f, 420f))
    val widths = remember(shown) { mutableStateListOf(*Array(shown.size) { 0f }) }
    val lined = remember(widths) { {
        var x = stage.side - scroll.value
        widths.map { Offset(x + it / 2, it / 2).also { one -> x += 2 * one.y + BETWEEN * stage.dp } }
    } }
    SideEffect {
        stage.shelved = shown.isNotEmpty()
        stage.stocked = stocked::value
        stage.lined = lined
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
        Arrangement.spacedBy(BETWEEN.dp),
    ) { shown.forEachIndexed { i, it -> Pill(it, it.app?.list, stage, palette, motion.listOpen && there, Modifier.onSizeChanged { widths[i] = it.width.toFloat() }, start) } }
}

private const val BETWEEN = 8

/** What is all but certain, above the dock, as far as there is room. */
@Composable
fun Hints(errands: () -> List<Errand>, stage: Stage, palette: Palette, start: (Errand, Rect) -> Unit) {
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
    val grown = all.map { key(it.id) { remember { Animatable(if (it.id in first) 1f else 0f) }.also { LaunchedEffect(it) { it.animateTo(1f, spring(.7f, 380f)) } } } }
    Layout(
        { all.forEachIndexed { i, it -> key(it.id) { Pill(it, it.app?.home, stage, palette, now.isNotEmpty() && !stage.motion.listOpen, Modifier.graphicsLayer { grown[i].value.let { alpha = it.coerceIn(0f, 1f); scaleX = it; scaleY = it } }, start) } } },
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
        stage.stood = { whole.map { Offset(from[it] + each[it].width / 2f, each[it].width / 2f * (grown.getOrNull(it)?.value ?: 1f)) } }
        layout(most, each.maxOf { it.height }) { for (i in whole) each[i].place(from[i].roundToInt(), 0) }
    }
}

@Composable
private fun Pill(it: Errand, art: Art?, stage: Stage, palette: Palette, able: Boolean, modifier: Modifier, start: (Errand, Rect) -> Unit) {
    val feel = LocalFeel.current
    val touch = remember { MutableInteractionSource() }
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val sign = rememberSign(it.icon, it.id)
    Row(
        Modifier
            .onGloballyPositioned { place[0] = it }
            .clickable(touch, null, able, role = Role.Button) {
                feel.press()
                start(it, place[0]?.takeIf(LayoutCoordinates::isAttached)?.boundsInRoot() ?: Rect.Zero)
            }
            .then(modifier)
            .height(Dp(stage.chip / stage.dp))
            .padding(start = 10.dp, end = 16.dp)
            .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(it.name, it.app?.name).joinToString() },
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(24.dp)) {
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
