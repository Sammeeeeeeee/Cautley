package app.cautley

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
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

/** The last stop on the rail: not a letter, but a way into search. */
const val SEARCH = '\u2315'

fun DrawScope.magnifier(x: Float, y: Float, size: Float, colour: Color, tall: Float = 1f) = withTransform({
    translate(x, y)
    scale(1f, tall, Offset.Zero)
}) {
    val line = size * .105f
    val lens = Offset(-size * .09f, -size * .09f)
    drawCircle(colour, size * .33f, lens, style = Stroke(line))
    drawLine(colour, lens + Offset(size * .245f, size * .245f), Offset(size * .42f, size * .42f), line, StrokeCap.Round)
}

/** The letters on the rail, and a wheel of them turning inside the drop. */
@Composable
fun Letters(stage: Stage, palette: Palette) {
    val motion = stage.motion
    val measurer = rememberTextMeasurer(64)
    val drop = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        if (motion.out < .005f) return@Canvas
        val big = Name.copy(fontSize = (44 * stage.dp).toSp())
        fun letter(char: Char, x: Float, y: Float, wide: Float, tall: Float, colour: Color) {
            if (char == SEARCH) return magnifier(x, y, 30 * stage.dp * wide, colour, tall / wide)
            val text = measurer.measure(char.toString(), big)
            withTransform({
                translate(x, y)
                scale(wide, tall, Offset.Zero)
            }) { drawText(text, colour, Offset(-text.size.width / 2f, -text.size.height / 2f)) }
        }
        val near = stage.gap.coerceAtLeast(1f)
        stage.letters.forEachIndexed { i, char ->
            val y = stage.letterY(i)
            val close = exp(-((y - motion.drop) / near).pow(2))
            val size = 15f / 44 * (1 + close * (.3f + motion.pulse * .25f))
            letter(char, stage.lettersX, y, size, size, lerp(palette.text, palette.ink, close))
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
                val size = at.width / (76 * stage.dp) * (.7f + .3f * face)
                letter(char, at.center.x, at.center.y + sin(turn) * at.height * .52f, size, size * face, palette.text.copy(alpha = face * face))
            }
        }
    }
}

/** The apps that start with the chosen letter, gathered beside it. */
@Composable
fun LetterApps(apps: List<App>, stage: Stage, palette: Palette, taps: Taps) {
    val motion = stage.motion
    var shown by remember { mutableStateOf(emptyList<App>()) }
    if (motion.letter != null) shown = apps
    val right = motion.side > 0
    shown.forEachIndexed { i, app ->
        key(app.id) {
            val enter = remember { Animatable(if (motion.out > .5f) .82f else 0f) }
            LaunchedEffect(Unit) { enter.animateTo(1f, spring(.7f, 380f)) }
            val lit = remember { Animatable(1f) }
            val chosen = motion.picked == -1 || motion.picked == i
            LaunchedEffect(chosen) { lit.animateTo(if (chosen) 1f else .3f, spring(1f, 900f)) }
            AppRow(
                app,
                palette.text,
                Modifier
                    .graphicsLayer {
                        val away = 1 - minOf(motion.lateOut(.02f + i * .015f), enter.value)
                        translationX = -motion.side * away * size.width
                        translationY = stage.gather(shown.size, i) - stage.row / 2
                        alpha = lit.value
                    }
                    .padding(start = if (right) 0.dp else 108.dp, end = if (right) 108.dp else 0.dp),
                stage,
                taps,
                enabled = motion.letter != null,
            )
        }
    }
}
