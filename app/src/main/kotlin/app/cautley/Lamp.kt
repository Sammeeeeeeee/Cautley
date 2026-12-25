package app.cautley

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.collection.lruCache
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** The light a photo stands in: what is left of its colours, a little less of them [near] than [far] away, and how much the clock is a [lamp]. */
@Immutable
data class Light(val far: Color = Color.White, val near: Color = Color.White, val lamp: Float = 0f) {
    /** Whether only light words can be read on it. */
    val dusk get() = lamp > .5f

    /** The same for a clock in these colours. While it is dark itself it does not shine. */
    fun on(palette: Palette) = copy(lamp = lamp * smooth(.2f, .5f, palette.text.luminance()))
    /** What the clock's [ink] looks like while it shines. */
    fun on(ink: Color) = if (lamp == 0f) ink else lerp(ink, Bulb.of(ink).looks, lamp)

    fun by(much: Float) = if (much == 0f) Light() else Light(lerp(Color.White, far, much), lerp(Color.White, near, much), lamp * much)
}

/** The light when the sun is this [high]: 1 as high as it gets, 0 where it rises and sets, and -1 deep in the night. */
fun light(high: Float): Light {
    val day = smooth(-.1f, .1f, high)
    fun left(i: Int, sky: Float): Float {
        val from = lerp(lerp(NIGHT[i], DUSK[i], smooth(-.45f, .05f, high)), DAY[i], smooth(-.02f, .5f, high))
        return (from * sky + lerp(LOW[i], HIGH[i], smooth(0f, .55f, high)) * day).coerceAtMost(1f).pow(1 / 2.2f)
    }
    fun left(sky: Float) = Color(left(0, sky), left(1, sky), left(2, sky))
    return Light(left(1.9f), left(1f), 1 - smooth(-.3f, .16f, high))
}

/** Red, green and blue of the sky and of the sun, by how much light there is. */
private val NIGHT = floatArrayOf(.018f, .027f, .06f)
private val DUSK = floatArrayOf(.15f, .13f, .24f)
private val DAY = floatArrayOf(.27f, .29f, .34f)
private val LOW = floatArrayOf(1.5f, .6f, .2f)
private val HIGH = floatArrayOf(.78f, .75f, .7f)

/** How high the sun is, if it is [up] or not and so far [through] the day or the night. */
fun high(up: Boolean, through: Float) = if (up) sin(PI.toFloat() * through) else -min(4 * min(through, 1 - through), 1f)

/** The light there is [now], if somebody wants it and there is a photo to [see] it on. */
@Composable
fun light(now: Long, choices: Choices, see: Boolean, stage: Stage): State<Light> {
    val context = LocalContext.current
    val sky = remember { Sky(context, choices) }
    val high = remember(now, choices.sun, choices.somewhere) { if (choices.sun) sky.at(now).let { (up, through) -> high(up, through) } else 1f }
    val on = shown(choices.sun && see && !Thrift.on)
    val falls = remember { Animatable(0f) }
    // By day there is nothing to see of it. So whoever switches it on sees one evening go by.
    LaunchedEffect(stage.evenings) {
        if (stage.evenings == 0 || high < -.3f || withTimeoutOrNull(10_000) { snapshotFlow { on.value }.first { it > 0 } } == null) return@LaunchedEffect
        falls.animateTo(1f, tween(1400))
        delay(2600)
        falls.animateTo(0f, tween(1400))
    }
    return remember(high) { derivedStateOf { if (on.value == 0f) Light() else light(lerp(high, min(high, -.5f), falls.value)).by(on.value) } }
}

/** How something of this colour [shines] on others: with all of its colour, or that of a bulb if it has none. And how it [looks] itself. */
class Bulb(ink: Color) {
    val shines: Color
    val looks: Color

    init {
        val lab = Lab(ink.toArgb())
        val full = vivid(.7f, lab.hue, .2f).convert(ColorSpaces.LinearSrgb)
        val most = max(full.red, max(full.green, full.blue))
        // Never so pure that what it falls on has no other colour left.
        fun shines(plain: Float, part: Float) = lerp(plain, lerp(.12f, 1f, part / most), lab.strength)
        shines = Color(shines(1f, full.red), shines(.8f, full.green), shines(.56f, full.blue))
        val white = (shines.red + shines.green + shines.blue) * .13f
        fun looks(it: Float) = (it * 1.1f + white).coerceAtMost(1f).pow(1 / 2.2f)
        looks = Color(looks(shines.red), looks(shines.green), looks(shines.blue))
    }

    companion object {
        private val all = lruCache<Color, Bulb>(8, create = ::Bulb)
        fun of(ink: Color) = all[ink]!!
    }
}

/** The light the figures shed, blurred more and more, and what those in front of the subject keep from it. */
class Shed(val air: Shader, val close: Shader, val around: Shader, val wide: Shader, val shade: Shader)

/** Puts the light of the clock into the air, and on what is in front of it in the photo, along the edges that face it. What it may know of the photo is how [near] everything is and which way it [leans]. */
class Shine(private val brush: Brushes, private val near: Bitmap?, private val leans: Bitmap?) {
    private val air = RuntimeShader(AIR + "half4 main(float2 p) { float3 c = added(p); return half4(half3(c), half(max(c.r, max(c.g, c.b)))); }")
    private val shader = RuntimeShader(AIR + BENDS + SHINE)
    private val paint = Paint()

    private fun DrawScope.paint(shader: RuntimeShader, alpha: Float) = drawContext.canvas.nativeCanvas.drawPaint(paint.also {
        it.shader = shader
        it.alpha = (alpha * 255).roundToInt()
    })

    private fun RuntimeShader.fill(shed: Shed, light: Light) {
        setInputShader("air", shed.air)
        setFloatUniform("lamp", light.lamp)
    }

    /** What the figures [behind] the subject and those [before] it shed. */
    fun shed(size: Size, behind: List<Pair<Path, Color>>, before: List<Pair<Path, Color>>) = Shed(
        seen(behind + before, size, 96, .03f to .55f, .1f to .45f),
        seen(behind, size, 96, .03f to 1f),
        seen(behind, size, 48, .1f to 1f),
        seen(behind, size, 24, .26f to 1f),
        seen(before, size, 48, .06f to 1f),
    )

    /** What hangs in the air around the figures, each in its colour. */
    fun air(scope: DrawScope, light: Light, alpha: Float, shed: Shed) {
        air.fill(shed, light)
        scope.paint(air, alpha)
    }

    /** What is in front, in the light of the figures behind it. Those before it leave it dark, so that they stay clear of it. */
    fun draw(scope: DrawScope, stage: Stage, light: Light, alpha: Float, shed: Shed) {
        val picture = brush.picture ?: return
        val front = picture.front ?: return
        val area = brush.lay(scope.size, stage) ?: return
        shader.setInputShader("photo", brush.sharp ?: return)
        shader.setInputShader("mask", brush.over(front.shape, area))
        shader.setInputShader("depth", brush.over(near ?: return, area))
        shader.setInputShader("leans", brush.over(leans ?: return, area))
        shader.bend(picture.bent.near ?: near, area, stage, picture.stands(brush.out))
        shader.fill(shed, light)
        shader.setInputShader("close", shed.close)
        shader.setInputShader("around", shed.around)
        shader.setInputShader("wide", shed.wide)
        shader.setInputShader("shade", shed.shade)
        shader.setFloatUniform("across", scope.size.width)
        shader.setFloatUniform("steep", STEEP * scope.size.width / area.width())
        shader.setFloatUniform("than", front.than / 255f)
        shader.setFloatUniform("far", light.far.red, light.far.green, light.far.blue)
        shader.setFloatUniform("near", light.near.red, light.near.green, light.near.blue)
        scope.paint(shader, alpha)
    }

    /** The [figures] blurred so much, each time with a part of their light, that a few pixels [across] the screen are enough. There is a quarter more on each side, for what shines in from there. */
    private fun seen(figures: List<Pair<Path, Color>>, size: Size, across: Int, vararg blurs: Pair<Float, Float>): Shader {
        val by = across / size.width
        val more = across / 4f
        val map = createBitmap((across + 2 * more).roundToInt(), (size.height * by + 2 * more).roundToInt())
        val canvas = Canvas(map).apply { translate(more, more); scale(by, by) }
        val paint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
        for ((blur, part) in blurs) {
            paint.maskFilter = BlurMaskFilter((blur * size.width - .5f) / .57735f, BlurMaskFilter.Blur.NORMAL)
            for ((path, colour) in figures) canvas.drawPath(path, paint.apply { color = colour.copy(alpha = part).toArgb() })
        }
        return brush.shader(map).apply { setLocalMatrix(Matrix().apply { setTranslate(-more, -more); postScale(1 / by, 1 / by) }) }
    }
}

/** How steep the steepest slope is that [leaning] knows, in all there is from far to near for one width of the photo. */
const val STEEP = 16f

private const val AIR = """
uniform shader air;
uniform float lamp;

float grain(float2 p) {
    return (fract(52.983 * fract(dot(p, float2(0.06711, 0.00584)))) - 0.5) / 170.0 * lamp;
}

float3 haze(float2 p) {
    return air.eval(p).rgb * 0.2 * lamp;
}

// The light that is there already is not known here. This is right where that is dark, and does less where it is not.
float3 added(float2 p) {
    return clamp((pow(haze(p) + 0.03, float3(1.0 / 2.2)) - 0.203) / 0.797 + grain(p), 0.0, 1.0);
}
"""

private const val SHINE = """
uniform shader photo;
uniform shader mask;
uniform shader depth;
uniform shader leans;
uniform shader close;
uniform shader around;
uniform shader wide;
uniform shader shade;
uniform float across;
uniform float steep;
uniform float than;
uniform float3 far;
uniform float3 near;

// The figures, blurred over so much of the screen.
float3 seen(float2 p, float much) {
    float t = log2(much / 0.045) / 1.83;
    return t < 1.0
        ? mix(close.eval(p).rgb, around.eval(p).rgb, max(t, 0.0))
        : mix(around.eval(p).rgb, wide.eval(p).rgb, min((t - 1.0) * 1.39, 1.0));
}

// How much of their light comes in on a side that faces this way.
float3 caught(float2 p, float2 faces, float reach, float much) {
    float2 r = float2(reach * across, 0.0);
    return max((seen(p + r.xy, much) - seen(p - r.xy, much)) * faces.x + (seen(p + r.yx, much) - seen(p - r.yx, much)) * faces.y, 0.0);
}

half4 main(float2 p) {
    float2 at = from(p);
    float front = mask.eval(at).a;
    if (front == 0.0) return half4(0.0);
    float before = max(depth.eval(at).r - than, 0.0) * 0.55;
    // Ground that comes nearer bit by bit has no edge where the clock stands on it.
    float clear = smoothstep(0.0, 0.05, before) * lamp;
    float2 slope = (leans.eval(at).rg - 0.5) * steep;
    // What faces whoever looks at it, or only leans back a little like the ground, has its back to the clock.
    float2 faces = -slope / length(float3(slope, 1.6));
    float reach = 0.02 + before;
    float3 edge = seen(p, 0.03 + before * 1.4) * 0.09 + seen(p, 0.4) * 0.1
        + caught(p, faces, reach, reach * 1.6) * 2.6 + caught(p, faces, 0.24, 0.36) * 2.4;
    float3 own = pow(photo.eval(at).rgb, float3(2.2));
    float3 lit = own * pow(mix(far, near, clear), float3(2.2)) + (own * 0.94 + 0.012) * edge * 5.6 * clear * (1.0 - 0.85 * shade.eval(p).a) + haze(p) * 0.35;
    lit = mix(lit, 1.0 - 0.2 * exp(-(lit - 0.8) / 0.2), step(0.8, lit));
    return half4(half3(clamp(pow(lit, float3(1.0 / 2.2)) + grain(p), 0.0, 1.0)), 1.0) * half(front);
}
"""
