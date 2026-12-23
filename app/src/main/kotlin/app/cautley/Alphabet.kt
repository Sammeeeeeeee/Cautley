package app.cautley

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** The last two stops on the rail are no letters: what was installed lately, and the way into search. */
const val NEW = '\u2913'
const val SEARCH = '\u2315'

/** Something that has just landed. */
private fun DrawScope.landed(x: Float, y: Float, size: Float, colour: Color, tall: Float) = withTransform({
    translate(x, y)
    scale(1f, tall, Offset.Zero)
}) {
    val line = size * LINE * 1.15f
    fun draw(vararg at: Pair<Float, Float>) = at.toList().zipWithNext { a, b ->
        drawLine(colour, Offset(a.first, a.second) * size, Offset(b.first, b.second) * size, line, StrokeCap.Round)
    }
    draw(0f to -.38f, 0f to .14f)
    draw(-.22f to -.07f, 0f to .15f, .22f to -.07f)
    draw(-.3f to .38f, .3f to .38f)
}

fun DrawScope.magnifier(x: Float, y: Float, size: Float, colour: Color, tall: Float = 1f) = withTransform({
    translate(x, y)
    scale(1f, tall, Offset.Zero)
}) {
    val line = size * LINE
    val lens = Offset(-size * .09f, -size * .09f)
    drawCircle(colour, size * .33f, lens, style = Stroke(line))
    drawLine(colour, lens + Offset(size * .245f, size * .245f), Offset(size * .42f, size * .42f), line, StrokeCap.Round)
}

/** The letters on the rail, and a wheel of them turning inside the drop. */
@Composable
fun Letters(stage: Stage, palette: Palette) {
    val motion = stage.motion
    val measurer = rememberTextMeasurer(0)
    val big = with(LocalDensity.current) { (44 * stage.dp).toSp() }
    val glyphs = remember(measurer, big, stage.letters) { Glyphs(measurer, Body.copy(fontSize = big)).also { stage.letters.forEach(it::get) } }
    val drop = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        if (motion.out < .005f) return@Canvas
        fun letter(char: Char, x: Float, y: Float, wide: Float, tall: Float, colour: Color) {
            if (char == SEARCH) return magnifier(x, y, 30 * stage.dp * wide, colour, tall / wide)
            if (char == NEW) return landed(x, y, 30 * stage.dp * wide, colour, tall / wide)
            val text = glyphs[char]
            withTransform({
                translate(x, y)
                scale(wide, tall, Offset.Zero)
            }) { drawText(text, colour, Offset(-text.size.width / 2f, -text.size.height / 2f)) }
        }
        val near = stage.gap.coerceAtLeast(1f)
        stage.letters.forEachIndexed { i, char ->
            val close = exp(-((stage.letterY(i) - motion.drop) / near).pow(2))
            val y = stage.letterAside(i)
            val size = 15f / 44 * (1 + close * (.3f + motion.pulse * .25f))
            // The drop shows this one itself.
            val clear = 1 - smooth(.5f, .95f, close) * smooth(.3f, .8f, motion.free)
            letter(char, stage.lettersX, y, size, size, lerp(palette.text, palette.ink, close).copy(alpha = clear))
        }
        val at = stage.drop
        if (at.width < 4 * stage.dp) return@Canvas
        drop.rewind()
        drop.addOval(at)
        clipPath(drop) {
            stage.letters.forEachIndexed { i, char ->
                val turn = (i - motion.reel) * 1.05f
                if (abs(turn) > 1.5f) return@forEachIndexed
                val face = cos(turn)
                // In the column there is no room for its neighbours.
                val seen = lerp(face * face, face.pow(12), motion.free.coerceIn(0f, 1f))
                val size = at.width / (76 * stage.dp) * (.7f + .3f * face)
                letter(char, at.center.x, at.center.y + sin(turn) * at.height * .52f, size, size * face, lerp(palette.text, palette.ink, motion.free.coerceIn(0f, 1f)).copy(alpha = seen))
            }
        }
    }
}

/** The apps that start with the chosen letter, gathered beside it. More than fit will scroll. */
@Composable
fun LetterApps(groups: Map<Char, List<App>>, stage: Stage, palette: Palette, taps: Taps) {
    val motion = stage.motion
    var shown by remember { mutableStateOf<Char?>(null) }
    if (motion.letter != null) shown = motion.letter
    val out by remember { derivedStateOf { motion.lateOut(.2f) > .001f || motion.out > .001f } }
    if (!out) return
    val right = motion.side > 0
    val apps = groups[shown].orEmpty()
    key(shown) {
        val list = rememberLazyListState()
        val started = remember { motion.out > .5f }
        val padding = remember(stage) {
            object : PaddingValues {
                override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 0.dp
                override fun calculateRightPadding(layoutDirection: LayoutDirection) = 0.dp
                override fun calculateTopPadding() = Dp(stage.gather(apps.size, shown) / stage.dp)
                override fun calculateBottomPadding() =
                    if (stage.overflows(apps.size)) Dp((stage.size.height - stage.floor) / stage.dp) else 0.dp
            }
        }
        LazyColumn(
            Modifier
                .fillMaxSize()
                // The strip beside the edge stays free for changing the letter.
                .padding(start = if (right) 0.dp else 64.dp, end = if (right) 64.dp else 0.dp)
                .faded(stage) { if (list.canScrollForward || list.canScrollBackward) 1f else 0f }
                .pointerInput(Unit) { detectTapGestures { motion.hideLetters() } },
            state = list,
            contentPadding = padding,
            userScrollEnabled = motion.letter != null && stage.overflows(apps.size),
            overscrollEffect = null,
        ) {
            itemsIndexed(apps, key = { _, app -> app.id }) { i, app ->
                val enter = remember { Animatable(if (started && !list.canScrollBackward) .82f else 1f) }
                LaunchedEffect(Unit) { enter.animateTo(1f, spring(.7f, 380f)) }
                AppRow(
                    app,
                    palette,
                    palette.text,
                    Modifier
                        .graphicsLayer {
                            val turn = (i - list.firstVisibleItemIndex).coerceIn(0, 12)
                            val away = 1 - minOf(motion.lateOut(.02f + turn * .015f), enter.value)
                            translationX = -motion.side * away * stage.size.width
                        }
                        .padding(start = if (right) 0.dp else 44.dp, end = if (right) 44.dp else 0.dp),
                    stage,
                    taps,
                    enabled = motion.letter != null,
                )
            }
        }
    }
}
