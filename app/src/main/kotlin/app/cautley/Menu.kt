package app.cautley

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.net.toUri
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class Held(val app: App, val shortcuts: List<Shortcut>, val archivable: Boolean)

/** What can be done with the app being held: what it offers itself, then what Cautley does. The glass opens out of its icon. */
@Composable
fun Menu(
    held: Held?, apps: Apps, choices: Choices, stage: Stage, palette: Palette,
    start: (App, Shortcut) -> Unit, change: (App) -> Unit, favourite: (App, App?) -> Unit,
) {
    val motion = stage.motion
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val shown by remember { derivedStateOf { motion.menuOpen || motion.menu > .01f } }
    if (held == null || !shown) return
    var swapping by remember(held) { mutableStateOf(false) }
    val app = held.app
    val pinned = app.id in choices.favourites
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
            .width(min(if (swapping) 224f else if (held.archivable) 340f else 316f, stage.size.width / stage.dp - 2 * SIDE).dp),
    ) {
        if (swapping) return@Column Row(Modifier.fillMaxWidth().height(72.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            apps.dock.forEach { old ->
                Canvas(
                    Modifier.weight(1f).height(72.dp).semantics { contentDescription = "Replace ${old.name}" }
                        .clickable(null, null) { favourite(app, old) },
                ) { old.home?.draw(this, center.x, center.y, 40 * density, palette) }
            }
        }
        if (held.shortcuts.isNotEmpty()) Spacer(Modifier.height(8.dp))
        held.shortcuts.forEach { shortcut ->
            Row(
                Modifier.fillMaxWidth().height(48.dp).clickable(null, null) { start(app, shortcut) }.padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(28.dp)) { shortcut.icon?.let { cover(it, size) } }
                BasicText(shortcut.name, Modifier.padding(start = 14.dp), Body.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = 1)
            }
        }
        Row(Modifier.fillMaxWidth().height(76.dp).padding(horizontal = 6.dp)) {
            Act("Favourite", palette, { star(it, pinned) }) {
                if (!pinned && apps.full) swapping = true else favourite(app, null)
            }
            Act("Icon", palette, { icon(it) }) {
                motion.moveMenu(false)
                change(app)
            }
            Act("Hide", palette, { eye(it, shut = true) }) {
                motion.moveMenu(false)
                scope.launch { apps.hide(app, true) }
            }
            Act("Info", palette, { info(it) }) {
                motion.moveMenu(false)
                apps.details(app, android.graphics.Rect())
            }
            if (held.archivable && android.os.Build.VERSION.SDK_INT >= 35) Act("Archive", palette, { box(it) }) {
                motion.moveMenu(false)
                apps.archive(app)
            }
            if (apps.mayRemove(app)) Act("Uninstall", palette, { bin(it) }) {
                motion.moveMenu(false)
                context.go(Intent(Intent.ACTION_DELETE, "package:${app.packageName}".toUri()).putExtra(Intent.EXTRA_USER, app.info.user))
            }
        }
    }
}

@Composable
fun RowScope.Act(name: String, palette: Palette, sign: DrawScope.(Color) -> Unit, act: () -> Unit) {
    val feel = LocalFeel.current
    Column(
        Modifier.weight(1f).fillMaxHeight().clickable(null, null) {
            feel.press()
            act()
        },
        Arrangement.Center, Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(22.dp)) { sign(palette.text) }
        BasicText(name, Modifier.padding(top = 6.dp), Number.copy(color = palette.text, fontWeight = FontWeight.Normal), softWrap = false, maxLines = 1)
    }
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

private fun DrawScope.icon(colour: Color) {
    val wide = size.width
    val line = wide * LINE
    drawRoundRect(colour, Offset(wide * .09f, wide * .09f), Size(wide * .82f, wide * .82f), CornerRadius(wide * .27f), style = Stroke(line))
    drawCircle(colour, wide * .16f)
}

fun DrawScope.eye(colour: Color, shut: Boolean) {
    val wide = size.width
    val line = wide * LINE
    drawPath(Path().apply {
        moveTo(wide * .06f, center.y)
        quadraticTo(center.x, center.y - wide * .58f, wide * .94f, center.y)
        quadraticTo(center.x, center.y + wide * .58f, wide * .06f, center.y)
        close()
    }, colour, style = Stroke(line, join = StrokeJoin.Round))
    drawCircle(colour, wide * .13f)
    if (shut) drawLine(colour, Offset(wide * .16f, wide * .14f), Offset(wide * .84f, wide * .86f), line, StrokeCap.Round)
}

private fun DrawScope.box(colour: Color) {
    val wide = size.width
    val line = wide * LINE
    val round = CornerRadius(wide * .07f)
    drawRoundRect(colour, Offset(wide * .08f, wide * .13f), Size(wide * .84f, wide * .24f), round, style = Stroke(line))
    drawPath(Path().apply {
        moveTo(wide * .16f, wide * .37f)
        lineTo(wide * .16f, wide * .88f)
        lineTo(wide * .84f, wide * .88f)
        lineTo(wide * .84f, wide * .37f)
    }, colour, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawLine(colour, Offset(wide * .4f, wide * .58f), Offset(wide * .6f, wide * .58f), line, StrokeCap.Round)
}

fun DrawScope.bin(colour: Color) {
    val wide = size.width
    val line = wide * LINE
    fun at(x: Float, y: Float) = Offset(x * wide, y * wide)
    drawLine(colour, at(.12f, .25f), at(.88f, .25f), line, StrokeCap.Round)
    drawLine(colour, at(.38f, .1f), at(.62f, .1f), line, StrokeCap.Round)
    drawPath(Path().apply {
        moveTo(wide * .22f, wide * .25f)
        lineTo(wide * .29f, wide * .92f)
        lineTo(wide * .71f, wide * .92f)
        lineTo(wide * .78f, wide * .25f)
    }, colour, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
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
