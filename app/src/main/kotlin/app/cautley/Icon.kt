package app.cautley

import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color as Tint
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** The styles. Anything else is the package name of an icon pack. */
const val ONE = "one"
const val REAL = "real"
const val OWN = "own"
const val TILE = "tile"
val STYLES = listOf(ONE, REAL, OWN, TILE)
private val SHAPES = setOf(ONE, OWN, TILE)
private const val THIN = "thin"

/** A picture from a pack, chosen by hand for one app. */
data class Chosen(val pack: String, val picture: String)

/** As many pixels as an icon covers in a list, so that it stays sharp on the finest screens. */
private val SIZE = max(160, (ICON * Resources.getSystem().displayMetrics.density).roundToInt())

/** An app's icon in one style. A shape has colours to be drawn in; a picture is drawn as it is. */
class Art(val image: ImageBitmap, private val style: String, private val tone: Tone, val plate: Tint, private val work: Boolean = false) {
    private fun one(palette: Palette) = if (work) palette.work.plate else palette.text
    private fun own(palette: Palette) = if (work) palette.work.plate else tone.own(palette.dark)
    private fun tile(palette: Palette) = if (work) palette.work.plate else tone.tile(palette.dark)

    fun draw(scope: DrawScope, x: Float, y: Float, size: Float, palette: Palette) = with(scope) {
        when (style) {
            ONE -> put(x, y, size * .73f, one(palette))
            THIN -> put(x, y, size, palette.text)
            OWN -> put(x, y, size * .84f, own(palette))
            TILE -> {
                withTransform({
                    translate(x, y)
                    scale(size / 2, size / 2, Offset.Zero)
                }) { drawPath(SHAPE, tile(palette)) }
                put(x, y, size * .58f, if (work) palette.work.sign else tone.onTile(palette.dark))
            }
            else -> put(x, y, size, null)
        }
    }

    /** The plate spreads to fill [at] with the icon in its middle. A bare shape floods with the app's own colour. */
    fun open(scope: DrawScope, at: androidx.compose.ui.geometry.Rect, corner: CornerRadius, icon: Float, t: Float, palette: Palette) = with(scope) {
        val bare = style == ONE || style == OWN || style == THIN
        val spread = if (bare) smooth(0f, .12f, t) else 1f
        val colour = if (style == TILE) tile(palette) else plate
        drawRoundRect(
            colour,
            at.center - Offset(at.width, at.height) * (spread / 2),
            Size(at.width * spread, at.height * spread),
            corner,
        )
        val x = at.center.x
        val y = at.center.y
        if (!bare) return@with draw(scope, x, y, icon, palette)
        val over = if (plate.luminance() > .45f) Tint(0xFF111114) else Tint.White
        put(x, y, if (style == THIN) icon else icon * .73f, androidx.compose.ui.graphics.lerp(if (style == OWN) own(palette) else one(palette), over, smooth(0f, .25f, t)))
    }

    private fun DrawScope.put(x: Float, y: Float, size: Float, colour: Tint?) = withTransform({
        translate(x - size / 2, y - size / 2)
        scale(size / image.width, size / image.height, Offset.Zero)
    }) { drawImage(image, colorFilter = colour?.let(ColorFilter::tint)) }
}

/** One icon turning into another: the second opens out of the middle of the first. */
fun DrawScope.icon(from: Art?, to: Art?, turned: Float, x: Float, y: Float, size: Float, palette: Palette) {
    val t = smooth(.1f, .9f, turned)
    if (t < 1 || to == null) from?.draw(this, x, y, size * (1 - .3f * t), palette)
    if (t <= 0 || to == null) return
    if (t == 1f) return to.draw(this, x, y, size, palette)
    val hole = Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset(x, y), size * .75f * t)) }
    clipPath(hole) { to.draw(this, x, y, size * (.7f + .3f * t), palette) }
}

/** The square with soft sides that every icon with a plate is cut to, one unit from its middle. Samsung has its own. */
private val SHAPE = if (Build.MANUFACTURER == "samsung") AdaptiveIconDrawable(null, null).run {
    bounds = Rect(0, 0, 200, 200)
    android.graphics.Path(iconMask).apply { transform(android.graphics.Matrix().apply { setTranslate(-100f, -100f); postScale(.01f, .01f) }) }
        .asComposePath()
} else Path().apply {
    for (i in 0 until 96) {
        val a = i * 2 * PI / 96
        val x = (abs(cos(a)).pow(2 / 4.8) * sign(cos(a))).toFloat()
        val y = (abs(sin(a)).pow(2 / 4.8) * sign(sin(a))).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

/** Draws any app in any style. */
class Icons(private val context: Context) {
    private val packs = HashMap<String, Pack?>()

    @Synchronized
    fun pack(name: String): Pack? = packs.getOrPut(name) { runCatching { Pack(context, name) }.getOrNull() }

    /** One picture from a pack, as the pack drew it. */
    fun picture(chosen: Chosen): Art? = pack(chosen.pack)?.picture(chosen.picture)?.let(::asDrawn)?.let { packed(it, Tone(0f, 0f), Tint.Transparent) }

    private fun packed(picture: Bitmap, tone: Tone, plate: Tint) = Art(picture.asImageBitmap(), if (picture.isThin()) THIN else REAL, tone, plate)

    private fun asDrawn(icon: Drawable) =
        if (icon is AdaptiveIconDrawable) whole(icon) else draw { icon.apply { setBounds(0, 0, SIZE, SIZE) }.draw(this) }

    /** A [work] app is a sign in the colour of work, whatever the style. */
    fun art(info: LauncherActivityInfo, wanted: String, chosen: Chosen? = null, work: Boolean = false): Art {
        val style = if (work && wanted !in SHAPES) TILE else wanted
        val icon = info.getIcon(0)
        val whole = whole(icon)
        val tone = if (style == OWN || style == TILE) tone(whole) else Tone(0f, 0f)
        val plate = plate(whole)
        val own = chosen?.let { pack(it.pack)?.picture(it.picture) }
        if (own != null) return if (style in SHAPES) Art(singleColour(own), style, tone(asDrawn(own)), plate, work) else packed(asDrawn(own), tone, plate)
        return when (style) {
            ONE, OWN, TILE -> Art(singleColour(icon), style, tone, plate, work)
            REAL -> Art(whole.asImageBitmap(), style, tone, plate)
            else -> packed(pack(style)?.icon(info.componentName)?.let(::asDrawn) ?: whole, tone, plate)
        }
    }

    fun sample(pack: String): Art = whole(context.packageManager.getApplicationIcon(pack)).let { Art(it.asImageBitmap(), REAL, Tone(0f, 0f), plate(it)) }

    /** The app's own icon, cut to one shape. An old icon that is a plate already grows to fill it. A bare logo gets a pale one. */
    private fun whole(icon: Drawable): Bitmap {
        val shape = android.graphics.Path(SHAPE.asAndroidPath()).apply {
            transform(android.graphics.Matrix().apply { setScale(SIZE / 2f, SIZE / 2f); postTranslate(SIZE / 2f, SIZE / 2f) })
        }
        if (icon is AdaptiveIconDrawable) return draw { withClip(shape) { layers(icon) } }
        val bare = draw { icon.apply { setBounds(0, 0, SIZE, SIZE) }.draw(this) }
        val plate = plateOf(bare.pixels())
        return draw {
            withClip(shape) {
                val inset = if (plate != null) 0 else (SIZE * .13f).toInt()
                drawColor(plate?.second ?: tone(bare).pale)
                drawBitmap(bare, plate?.first, Rect(inset, inset, SIZE - inset, SIZE - inset), Paint(Paint.FILTER_BITMAP_FLAG))
            }
        }
    }

    /** Where the icon is, and the colour of its rim, if it is nearly as solid as a disc or a square. */
    private fun plateOf(pixels: IntArray): Pair<Rect, Int>? {
        val solid = pixels.indices.filter { Color.alpha(pixels[it]) > 230 }
        if (solid.size < SIZE * SIZE * .3f) return null
        val box = Rect(solid.minOf { it % SIZE }, solid.first() / SIZE, solid.maxOf { it % SIZE } + 1, solid.last() / SIZE + 1)
        if (solid.size < box.width() * box.height() * .74f || abs(box.width() - box.height()) > SIZE * .06f) return null
        val rim = box.width() / 14
        val sides = listOf(
            box.centerX() to box.top + rim, box.centerX() to box.bottom - 1 - rim,
            box.left + rim to box.centerY(), box.right - 1 - rim to box.centerY(),
        ).map { (x, y) -> pixels[y * SIZE + x] }
        fun mean(part: (Int) -> Int) = sides.sumOf(part) / sides.size
        return box to Color.rgb(mean(Color::red), mean(Color::green), mean(Color::blue))
    }

    /** The colour at the edge of an icon, for the window it opens into. */
    private fun plate(whole: Bitmap) = Tint(whole.getPixel(SIZE / 2, (SIZE * .05f).toInt())).copy(alpha = 1f)

    /** The hue most of an icon's colour is in. */
    private fun tone(icon: Bitmap): Tone {
        val pixels = icon.pixels()
        val a = FloatArray(24)
        val b = FloatArray(24)
        val weight = FloatArray(24)
        for (i in pixels.indices step 7) if (Color.alpha(pixels[i]) > 200) {
            val lab = Lab(pixels[i])
            if (lab.chroma < .04f) continue
            val bin = (lab.hue / 15).toInt().coerceIn(0, 23)
            a[bin] += lab.a * lab.chroma
            b[bin] += lab.b * lab.chroma
            weight[bin] += lab.chroma
        }
        val most = weight.indices.maxBy { weight[it] }
        if (weight[most] < pixels.size / 7 * .003f) return Tone(0f, 0f)
        return Tone(sqrt(a[most] * a[most] + b[most] * b[most]) / weight[most], hue(a[most], b[most]))
    }
}

/** Thin art in white or black alone is made for one wallpaper. It takes the colour of the text instead. */
private fun Bitmap.isThin(): Boolean {
    var white = 0
    var black = 0
    for (it in pixels()) if (Color.alpha(it) > 128) {
        val r = Color.red(it)
        val g = Color.green(it)
        val b = Color.blue(it)
        if (minOf(r, g, b) > 225) white++ else if (maxOf(r, g, b) < 30) black++ else return false
    }
    return (white == 0) != (black == 0) && white + black < SIZE * SIZE / 2
}

private fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

private fun Canvas.layers(icon: AdaptiveIconDrawable) {
    // An adaptive layer is half as big again as the part that shows.
    val over = SIZE / 4
    listOfNotNull(icon.background, icon.foreground).forEach {
        it.bounds = Rect(-over, -over, SIZE + over, SIZE + over)
        it.draw(this)
    }
}

/**
 * Any app icon as one white shape, ready to tint. Uses the app's themed icon if it has one.
 * Otherwise finds the plate the logo sits on and keeps whatever stands out from it.
 */
private fun singleColour(icon: Drawable): ImageBitmap {
    val adaptive = icon as? AdaptiveIconDrawable
    val themed = adaptive?.monochrome
    val pixels = draw {
        val over = SIZE / 4
        when {
            themed != null -> themed.apply { bounds = Rect(-over, -over, SIZE + over, SIZE + over) }.draw(this)
            adaptive != null -> layers(adaptive)
            else -> icon.apply { setBounds(0, 0, SIZE, SIZE) }.draw(this)
        }
    }.pixels()
    val alpha = FloatArray(pixels.size) { Color.alpha(pixels[it]) / 255f }
    if (themed == null) standOut(pixels, alpha)
    return fit(alpha)
}

private fun standOut(pixels: IntArray, alpha: FloatArray) {
    val shades = IntArray(4096)
    var solid = 0
    for (i in pixels.indices) if (alpha[i] > .9f) {
        shades[shade(pixels[i])]++
        solid++
    }
    // A bare logo with no plate behind it is already the shape we want.
    if (solid < pixels.size * .45f) return
    val plate = shades.indices.maxBy { shades[it] }
    var r = 0
    var g = 0
    var b = 0
    for (i in pixels.indices) if (alpha[i] > .9f && shade(pixels[i]) == plate) {
        r += Color.red(pixels[i])
        g += Color.green(pixels[i])
        b += Color.blue(pixels[i])
    }
    r /= shades[plate]
    g /= shades[plate]
    b /= shades[plate]
    val distances = IntArray(443)
    val far = FloatArray(pixels.size) { i ->
        val dr = Color.red(pixels[i]) - r
        val dg = Color.green(pixels[i]) - g
        val db = Color.blue(pixels[i]) - b
        sqrt((dr * dr + dg * dg + db * db).toFloat()).also { if (alpha[i] > .9f) distances[it.toInt()]++ }
    }
    var beyond = (solid * .03f).toInt()
    var most = distances.lastIndex
    while (most > 0 && distances[most] <= beyond) beyond -= distances[most--]
    if (most < 24) return
    for (i in alpha.indices) alpha[i] *= smooth(.2f, .65f, far[i] / most)
}

/** Four bits of each channel, so that near-identical colours count as one. */
private fun shade(pixel: Int) = (Color.red(pixel) shr 4 shl 8) or (Color.green(pixel) shr 4 shl 4) or (Color.blue(pixel) shr 4)

/** Crops to the shape and balances its size, so wide, tall and square logos look equal. */
private fun fit(alpha: FloatArray): ImageBitmap {
    var left = SIZE
    var right = 0
    var top = SIZE
    var bottom = 0
    for (i in alpha.indices) if (alpha[i] > .15f) {
        left = min(left, i % SIZE)
        right = max(right, i % SIZE + 1)
        top = min(top, i / SIZE)
        bottom = max(bottom, i / SIZE + 1)
    }
    if (right <= left) return createBitmap(SIZE, SIZE, Bitmap.Config.ALPHA_8).asImageBitmap()
    val w = (right - left).toFloat()
    val h = (bottom - top).toFloat()
    val scale = min(SIZE / max(w, h), .88f * SIZE / sqrt(w * h))
    val shape = Bitmap.createBitmap(
        IntArray(alpha.size) { Color.argb((alpha[it] * 255).toInt(), 255, 255, 255) },
        SIZE, SIZE, Bitmap.Config.ARGB_8888,
    )
    // It has no colour of its own, so a quarter of the memory will do.
    return draw(Bitmap.Config.ALPHA_8) {
        val target = RectF(0f, 0f, w * scale, h * scale)
        target.offset((SIZE - target.width()) / 2, (SIZE - target.height()) / 2)
        drawBitmap(shape, Rect(left, top, right, bottom), target, Paint(Paint.FILTER_BITMAP_FLAG))
    }.asImageBitmap()
}

private inline fun draw(config: Bitmap.Config = Bitmap.Config.ARGB_8888, block: Canvas.() -> Unit): Bitmap = createBitmap(SIZE, SIZE, config).also { Canvas(it).block() }
