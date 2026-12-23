package app.cautley

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private val ICON = 27.dp

/** What a tap or a long press on an app does. The rectangle is where it was on screen. */
class Taps(val open: (App, Rect) -> Unit, val details: (App, Rect) -> Unit)

/**
 * Every app, A to Z. The first four rows are left empty: the dock's own icons travel up into them.
 * [searching] closes that gap while there is something typed.
 */
@Composable
fun AppList(
    apps: List<App>,
    top: List<Top>,
    pressed: List<MutableInteractionSource>,
    typed: Boolean,
    searching: () -> Float,
    list: LazyListState,
    stretch: Stretch,
    stage: Stage,
    palette: Palette,
    taps: Taps,
) {
    val open = stage.motion.listOpen
    val padding = remember(stage) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 0.dp
            override fun calculateRightPadding(layoutDirection: LayoutDirection) = 0.dp
            override fun calculateTopPadding() = Dp((stage.first - stage.row / 2) / stage.dp)
            override fun calculateBottomPadding() = Dp((stage.size.height - stage.keyboardTop) / stage.dp + 110)
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().then(if (open) Modifier else Modifier.clearAndSetSemantics {}),
        state = list,
        contentPadding = padding,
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
                        it.app, pressed[i], Modifier.offset(48.dp - ICON / 2),
                        Modifier.fillMaxWidth().height(Dp(stage.row / stage.dp)), taps,
                    )
                }
            }
        }
        itemsIndexed(apps, key = { _, app -> app.id }) { i, app ->
            AppRow(
                app,
                if (typed && i == 0) palette.ink else palette.text,
                Modifier
                    .animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = spring(.8f, 500f))
                    .graphicsLayer { translationY = stage.rowShift(list.top(app.id), stretch) },
                stage,
                taps,
                enabled = open,
            )
        }
    }
}

private fun LazyListState.top(key: Any) =
    layoutInfo.visibleItemsInfo.find { it.key == key }?.let { (it.offset - layoutInfo.viewportStartOffset).toFloat() } ?: 0f

/** How far a row resting at [y] is from there: below the screen while closed, and stretched by a scroll. */
private fun Stage.rowShift(y: Float, stretch: Stretch): Float {
    val place = (y + row / 2 - first) / row
    val below = size.height + 20 * dp - first - min(place, TOP.toFloat()) * row + (place - TOP).coerceAtLeast(0f) * 15 * dp
    return (1 - motion.rowOpen(place.coerceAtLeast(0f))) * below + stretched(place, stretch)
}

private fun Stage.stretched(place: Float, stretch: Stretch) =
    -stretch.value * min(abs(place - 6), 9f) * .16f * row

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppRow(app: App, colour: Color, modifier: Modifier, stage: Stage, taps: Taps, enabled: Boolean = true) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .96f else 1f, spring(.6f, 900f))
    val place = remember { Place() }
    Row(
        modifier
            .fillMaxWidth()
            .height(Dp(stage.row / stage.dp))
            .combinedClickable(
                source,
                indication = null,
                enabled = enabled,
                onLongClick = { taps.details(app, place.bounds) },
                onClick = { taps.open(app, place.bounds) },
            )
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, .5f)
            }
            .padding(start = 48.dp - ICON / 2, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(ICON).onGloballyPositioned { place.at = it }) {
            icon(app, size.width / 2, size.height / 2, size.width, colour)
        }
        BasicText(
            app.name,
            Modifier.padding(start = 34.dp - ICON / 2),
            Name.copy(color = colour),
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
        )
    }
}

class Place {
    var at: LayoutCoordinates? = null
    val bounds get() = at?.takeIf { it.isAttached }?.boundsInWindow() ?: Rect.Zero
}

/** The four most used apps: a row of icons in the dock, and the first rows of the list. */
class Top(val app: App, val name: TextLayoutResult, val scale: () -> Float)

@Composable
fun rememberTop(apps: List<App>, pressed: List<MutableInteractionSource>, stage: Stage): List<Top> {
    val measurer = rememberTextMeasurer()
    val scales = pressed.map { source ->
        val down by source.collectIsPressedAsState()
        animateFloatAsState(if (down) .86f else 1f, spring(.5f, 900f))
    }
    val width = ((stage.size.width - 106 * stage.dp).roundToInt()).coerceAtLeast(0)
    return remember(apps, stage, width) {
        apps.mapIndexed { i, app ->
            val name = measurer.measure(
                app.name, Name, TextOverflow.Ellipsis, maxLines = 1,
                constraints = Constraints(maxWidth = width),
            )
            Top(app, name) { scales[i].value }
        }
    }
}

/**
 * Draws [top] wherever it has got to. Inside the dock it belongs on the glass and must stay sharp;
 * outside it belongs on the sheet behind. [onGlass] says which of the two this is.
 */
@Composable
fun TopApps(
    top: List<Top>, onGlass: Boolean, searching: () -> Float,
    list: LazyListState, stretch: Stretch, stage: Stage, palette: Palette,
) = Canvas(Modifier.fillMaxSize()) {
    val scrolled = list.layoutInfo.run {
        visibleItemsInfo.firstOrNull()?.takeIf { it.index == 0 }?.let { it.offset - viewportStartOffset - beforeContentPadding } ?: -100_000
    }
    top.forEachIndexed { i, it ->
        val open = stage.motion.rowOpen(i * .6f)
        val rest = stage.first + i * stage.row + scrolled.coerceAtLeast(-(stage.first + 5 * stage.row).toInt()) + stage.stretched(i.toFloat(), stretch)
        val y = lerp(stage.dockY, rest, open)
        val x = lerp(stage.slot(i, top.size), stage.column, smooth(.08f, .94f, open)) - searching() * size.width
        val icon = lerp(32f, 27f, open.coerceIn(0f, 1f)) * stage.dp * lerp(it.scale(), 1f, open.coerceIn(0f, 1f))
        if (y < -stage.row) return@forEachIndexed
        val inDock = open < .45f
        if (onGlass) {
            if (inDock) clipRect(top = stage.glass.top) { icon(it.app, x, y, icon, palette.text) }
            return@forEachIndexed
        }
        if (inDock) clipRect(bottom = stage.glass.top) { icon(it.app, x, y, icon, palette.text) }
        else icon(it.app, x, y, icon, palette.text)
        val told = smooth(.62f, .98f, open)
        if (told > 0) clipRect(left = x + 18 * stage.dp, right = x + 18 * stage.dp + (it.name.size.width + 24 * stage.dp) * told) {
            drawText(it.name, palette.text, Offset(x + (34 - (1 - told) * 18) * stage.dp, y - it.name.size.height / 2f))
        }
    }
}

private fun DrawScope.icon(app: App, x: Float, y: Float, size: Float, colour: Color) {
    val image = app.icon ?: return
    withTransform({
        translate(x - size / 2, y - size / 2)
        scale(size / image.width, size / image.height, Offset.Zero)
    }) { drawImage(image, colorFilter = ColorFilter.tint(colour)) }
}

/** What a finger can hit where [TopApps] draws: icons in the dock while closed, rows of the list while open. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Target(app: App, source: MutableInteractionSource, icon: Modifier, modifier: Modifier, taps: Taps) {
    val place = remember { Place() }
    Box(
        modifier
            .semantics { contentDescription = app.name }
            .combinedClickable(
                source,
                indication = null,
                onLongClick = { taps.details(app, place.bounds) },
                onClick = { taps.open(app, place.bounds) },
            ),
        Alignment.CenterStart,
    ) { Box(icon.size(ICON).onGloballyPositioned { place.at = it }) }
}

@Composable
fun DockTargets(top: List<Top>, pressed: List<MutableInteractionSource>, stage: Stage, taps: Taps) = top.forEachIndexed { i, it ->
    val half = 36 * stage.dp
    Target(
        it.app, pressed[i], Modifier.offset(36.dp - ICON / 2),
        Modifier
            .offset { IntOffset((stage.slot(i, top.size) - half).roundToInt(), (stage.dockY - half).roundToInt()) }
            .size(72.dp),
        taps,
    )
}
