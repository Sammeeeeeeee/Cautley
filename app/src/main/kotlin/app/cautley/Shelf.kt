package app.cautley

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** What is likely to be done next, on the search bar. While somebody looks, nothing on it moves by itself. */
@Composable
fun Shelf(errands: List<Errand>, typed: Boolean, stage: Stage, palette: Palette, start: (Errand, Rect) -> Unit) {
    val motion = stage.motion
    var shown by remember { mutableStateOf(errands) }
    val scroll = rememberScrollState()
    LaunchedEffect(errands, motion.listOpen) {
        if (motion.listOpen && shown.isNotEmpty()) return@LaunchedEffect
        shown = errands
        scroll.scrollTo(0)
    }
    val there = shown.isNotEmpty() && !typed
    val stocked = animateFloatAsState(if (there) 1f else 0f, spring(.85f, 420f))
    SideEffect {
        stage.shelved = shown.isNotEmpty()
        stage.stocked = stocked::value
    }
    val open by remember { derivedStateOf { motion.listOpen || motion.open >= .01f } }
    if (shown.isEmpty() || !open) return
    Row(
        Modifier
            .graphicsLayer {
                translationY = stage.glass.top
                shape = Pane(Rect(stage.bar.left, 0f, stage.bar.right, stage.shelf), stage.round)
                clip = true
                alpha = smooth(.5f, 1f, stage.shelf / stage.tier)
            }
            .fillMaxWidth()
            .height(Dp(stage.tier / stage.dp))
            .draggable(
                rememberDraggableState { motion.drag(-it / stage.travel) }, Orientation.Vertical, enabled = motion.listOpen,
                onDragStarted = { motion.grab() }, onDragStopped = { motion.settle(-it / stage.travel) },
            )
            .horizontalScroll(scroll, enabled = motion.listOpen && there)
            .padding(horizontal = (SIDE + 10).dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        if (there && !motion.tucked && !motion.atWork) for (it in shown) Pill(it, it.app?.list, stage, palette, motion.listOpen, Modifier.height(Dp(stage.tier / stage.dp)).padding(vertical = 6.dp).background(palette.text.copy(alpha = .09f), CircleShape), start)
    }
}

/** The one thing that is all but certain, above the dock. */
@Composable
fun Hint(errand: Errand?, stage: Stage, palette: Palette, start: (Errand, Rect) -> Unit) {
    val up = animateFloatAsState(if (errand == null) 0f else 1f, spring(.7f, 380f))
    // It keeps what it said until it has gone.
    var last by remember { mutableStateOf(errand) }
    SideEffect {
        if (errand != null) last = errand
        stage.hints = errand != null
        stage.hinted = up::value
    }
    val there by remember { derivedStateOf { stage.above > .01f } }
    val it = errand ?: last
    // Nobody can tap what they cannot see.
    if (it == null || !there) return
    Box(Modifier.fillMaxWidth().graphicsLayer {
        translationY = stage.pill.center.y - size.height / 2
        alpha = if (stage.posing) 0f else smooth(.3f, .9f, stage.above)
        lerp(.7f, 1f, stage.above).let { scaleX = it; scaleY = it }
    }, Alignment.Center) {
        Pill(it, it.app?.home, stage, palette, errand != null && !stage.motion.listOpen, Modifier.onSizeChanged { stage.wide = it.width.toFloat() }.height(Dp(stage.chip / stage.dp + 8)).widthIn(max = Dp(stage.size.width / stage.dp - 2 * MARGIN)), start)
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
            .padding(start = 8.dp, end = 14.dp)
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

/** The upper floor of the glass, with its round corners. */
private data class Pane(val box: Rect, val round: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
        Outline.Rounded(RoundRect(box, CornerRadius(round), CornerRadius(round), CornerRadius.Zero, CornerRadius.Zero))
}
