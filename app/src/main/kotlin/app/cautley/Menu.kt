package app.cautley

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class Held(val app: App)

/** What can be done with the app being held. The glass opens out of its icon. */
@Composable
fun Menu(held: Held?, apps: Apps, choices: Choices, stage: Stage, palette: Palette, favourite: (App, App?) -> Unit) {
    val motion = stage.motion
    val shown by remember { derivedStateOf { motion.menuOpen || motion.menu > .01f } }
    if (held == null || !shown) return
    var swapping by remember(held) { mutableStateOf(false) }
    val pinned = held.app.id in choices.favourites
    if (motion.menuOpen) Box(Modifier.fillMaxSize().clickable(null, null) { motion.moveMenu(false) })
    Column(
        Modifier
            .offset { stage.menuOpen.topLeft.let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
            .onSizeChanged { stage.menuSize = it.toSize() }
            .graphicsLayer {
                val whole = stage.menuOpen
                val now = stage.menu
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = now.width / whole.width.coerceAtLeast(1f)
                scaleY = now.height / whole.height.coerceAtLeast(1f)
                translationX = now.left - whole.left
                translationY = now.top - whole.top
                alpha = smooth(.3f, .9f, motion.menu)
            }
            .size(212.dp, if (swapping) 72.dp else 112.dp)
            .padding(vertical = if (swapping) 0.dp else 8.dp),
    ) {
        if (swapping) Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            apps.dock.forEach { old ->
                Canvas(
                    Modifier.weight(1f).height(72.dp).semantics { contentDescription = "Replace ${old.name}" }
                        .clickable(null, null) { favourite(held.app, old) },
                ) { old.home?.draw(this, center.x, center.y, 40 * density, palette) }
            }
        } else {
            Choice(if (pinned) "Remove favourite" else "Favourite", palette, { star(it, pinned) }) {
                if (!pinned && apps.full) swapping = true else favourite(held.app, null)
            }
            Choice("App info", palette, { info(it) }) {
                motion.moveMenu(false)
                apps.details(held.app, android.graphics.Rect())
            }
        }
    }
}

@Composable
private fun Choice(name: String, palette: Palette, sign: DrawScope.(Color) -> Unit, act: () -> Unit) = Row(
    Modifier.fillMaxWidth().height(48.dp).clickable(null, null, onClick = act).padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Canvas(Modifier.size(22.dp)) { sign(palette.text) }
    BasicText(name, Modifier.padding(start = 12.dp), Body.copy(color = palette.text), maxLines = 1)
}

private fun DrawScope.star(colour: Color, full: Boolean) {
    val wide = size.width
    val path = Path().apply {
        for (i in 0 until 10) {
            val a = -PI / 2 + i * PI / 5
            val r = wide * if (i % 2 == 0) .46f else .21f
            val at = Offset(center.x + (r * cos(a)).toFloat(), center.y + wide * .03f + (r * sin(a)).toFloat())
            if (i == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y)
        }
        close()
    }
    if (full) drawPath(path, colour, style = Fill)
    drawPath(path, colour, style = Stroke(wide * LINE, join = StrokeJoin.Round))
}

private fun DrawScope.info(colour: Color) {
    val wide = size.width
    val line = wide * LINE
    drawCircle(colour, wide * .43f, style = Stroke(line))
    drawLine(colour, Offset(center.x, center.y - wide * .02f), Offset(center.x, center.y + wide * .2f), line, StrokeCap.Round)
    drawCircle(colour, line * .62f, Offset(center.x, center.y - wide * .2f))
}

/** Every line drawn on the glass is this thick, for its size. */
const val LINE = .085f
