package app.cautley

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ComposeShader
import android.graphics.LightingColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Paints with the wallpaper, exactly where the wallpaper is. */
class Brushes(val picture: Picture?) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val sharp = picture?.sharp?.asAndroidBitmap()?.let(::shader)
    private val soft = picture?.soft?.asAndroidBitmap()?.let(::shader)
    private val matrix = Matrix()
    private val cuts = mutableMapOf<Bitmap, Pair<BitmapShader, ComposeShader>>()
    private val fars = mutableMapOf<ImageBitmap, BitmapShader>()
    /** How much of what is in front of the clock is there. As much is blurred behind it. */
    var out = 0f
    /** What this light leaves of its colours. */
    var tone = Color.White

    /** Smooth at any size. One shader inside another takes no notice of what the paint says about that. */
    fun shader(bitmap: Bitmap) = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }

    private fun lay(image: ImageBitmap, area: Size, stage: Stage) = matrix.apply {
        val by = max(area.width / image.width, area.height / image.height) * stage.zoom
        setScale(by, by)
        postTranslate((area.width - image.width * by) / 2, (area.height - image.height * by) / 2 - stage.lift)
    }

    /** Fills [path] with the wallpaper, or its [blurred] copy. False if there is none to be had. */
    fun fill(scope: DrawScope, path: Path, blurred: Boolean, stage: Stage, alpha: Float): Boolean {
        val image = (if (blurred) picture?.soft else picture?.sharp) ?: return false
        val shader = (if (blurred) soft else sharp) ?: return false
        fun draw(image: ImageBitmap, shader: BitmapShader, alpha: Float) {
            if (!blurred && picture!!.bent.draw(scope, image, scope.size.under(image.asAndroidBitmap(), stage.zoom), stage, picture.stands(out), alpha, path = path, filter = filter())) return
            shader.setLocalMatrix(lay(image, scope.size, stage))
            paint.shader = shader
            paint.alpha = (alpha * 255).roundToInt()
            paint.colorFilter = filter()
            scope.drawContext.canvas.nativeCanvas.drawPath(path, paint)
        }
        draw(image, shader, alpha)
        if (blurred || out == 0f) return true
        val now = picture?.fars().orEmpty()
        fars.keys.retainAll(now.map { it.first }.toSet())
        for ((far, much) in now) draw(far, fars.getOrPut(far) { shader(far.asAndroidBitmap()) }, alpha * much * out)
        return true
    }

    private fun filter() = if (tone == Color.White) null else LightingColorFilter(tone.toArgb(), 0)

    /** Puts the photo in its place, and says where that is. */
    fun lay(size: Size, stage: Stage): RectF? {
        val image = picture?.sharp ?: return null
        val at = lay(image, size, stage)
        sharp?.setLocalMatrix(at)
        return RectF(0f, 0f, image.width.toFloat(), image.height.toFloat()).also(at::mapRect)
    }

    /** Something known [about] the photo, laid over all of this [area] that it covers. */
    fun over(about: Bitmap, area: RectF, shader: BitmapShader = shader(about)) = shader.apply {
        setLocalMatrix(Matrix().apply { setRectToRect(RectF(0f, 0f, about.width.toFloat(), about.height.toFloat()), area, Matrix.ScaleToFit.FILL) })
    }

    /** Draws only what of the photo is in front of the clock, over whatever is there. */
    fun front(scope: DrawScope, stage: Stage, alpha: Float) {
        if (alpha <= 0) return
        val area = lay(scope.size, stage) ?: return
        val fronts = picture!!.fronts()
        cuts.keys.retainAll(fronts.map { it.first.shape }.toSet())
        for ((front, much) in fronts) {
            if (picture.bent.draw(scope, picture.sharp!!, area, stage, picture.stands(out), alpha * much, front.shape, filter = filter())) continue
            val (mask, cut) = cuts.getOrPut(front.shape) { shader(front.shape).let { it to ComposeShader(sharp!!, it, PorterDuff.Mode.DST_IN) } }
            over(front.shape, area, mask)
            paint.shader = cut
            paint.alpha = (alpha * much * 255).roundToInt()
            paint.colorFilter = filter()
            scope.drawContext.canvas.nativeCanvas.drawRect(area, paint)
        }
    }
}

/** Fills the outline of a figure that is this [size], in one colour or from one down to the next. */
fun DrawScope.fill(path: Path, inks: List<Color>, fill: Fill, palette: Palette, stage: Stage, brush: Brushes, alpha: Float, size: Float) {
    val shape = path.asComposePath()
    val at = shape.getBounds()
    fun paint(of: (Color) -> Color = { it }) = if (inks.size == 1) SolidColor(of(inks[0])) else Brush.verticalGradient(inks.map(of), at.top, at.bottom)
    when (fill) {
        Fill.Solid -> drawPath(shape, paint(), alpha)
        Fill.Outline -> drawPath(shape, paint(), alpha, Stroke(4 * stage.dp * (size / (300 * stage.dp)).coerceAtMost(1f).pow(.6f), join = StrokeJoin.Round))
        Fill.Window ->
            if (!brush.fill(this, path, false, stage, alpha)) drawPath(shape, paint(), alpha)
            // The photo takes on more than one colour, for there is only one ground.
            else if (palette.inks.isNotEmpty()) drawPath(shape, paint(), alpha, blendMode = BlendMode.Color)
        Fill.Glass -> {
            if (palette.photo) brush.fill(this, path, true, stage, alpha)
            // The smaller, the less of the photo it can afford to show.
            drawPath(shape, paint(palette::stained), lerp(.75f, .5f, smooth(60 * stage.dp, 240 * stage.dp, size)) * alpha)
            // Lit from the upper left, with an answer from the lower right, like the dock.
            drawPath(
                shape,
                Brush.linearGradient(0f to Color.White.copy(alpha = .95f), .5f to Color.White.copy(alpha = .12f), 1f to Color.White.copy(alpha = .6f), start = at.topLeft, end = at.bottomRight),
                alpha, Stroke(1.4f * stage.dp, join = StrokeJoin.Round),
            )
        }
    }
}

/** This [ink], but clear of the others, which are all as light or as dark as each other, and of a photo that is seen through the clock. */
fun Palette.against(ink: Color) = Lab(ink.toArgb()).let { vivid(if (dark) .42f else .86f, it.hue, .17f * it.strength) }

/** Glass of this colour: lit on what is dark, smoked on what is light. */
private fun Palette.stained(ink: Color) = Lab(ink.toArgb()).let { vivid(if (dark) .85f else .5f, it.hue, .14f * it.strength) }

/** All sixty seconds round the sun, or as many stars round the moon, those that have been lit. */
fun DrawScope.rays(middle: Offset, half: Float, by: Float, second: Int, stars: Boolean, colour: Color, dp: Float) {
    for (i in 0 until 60) {
        val way = Offset(sin(i * PI.toFloat() / 30), -cos(i * PI.toFloat() / 30)) * by
        val alpha = if (i <= second) 1f else .28f
        if (stars) drawCircle(colour, (if (i % 5 == 0) 3f else 1.8f) * dp * by, middle + way * (half + 14 * dp), alpha)
        else drawLine(colour, middle + way * (half + 9 * dp), middle + way * (half + (if (i % 5 == 0) 20 else 16) * dp), 3 * dp * by, StrokeCap.Round, alpha = alpha)
    }
}

/** Draws only so [much] of something, which reaches no further than [more] beyond [path]. */
inline fun DrawScope.faded(much: Float, path: Path, more: Float, draw: () -> Unit) {
    if (much >= 1) return draw()
    val box = RectF().also { path.computeBounds(it, false) }.apply { inset(-more, -more) }
    val canvas = drawContext.canvas.nativeCanvas
    canvas.saveLayerAlpha(box, (much * 255).roundToInt())
    draw()
    canvas.restore()
}
