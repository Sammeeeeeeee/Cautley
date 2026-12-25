package app.cautley

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/** How far the farthest thing in a photo ever goes, in dp. */
private const val REACH = 32

/** How far to one side somebody looks at the photo from. However the phone is held, before long that is straight on. */
class Tilt {
    /** From -1 to 1, to the right and down. */
    var at by mutableStateOf(Offset.Zero)
        private set
    private var to = Offset.Zero
    private val woken = Channel<Unit>(Channel.CONFLATED)

    /** The phone has turned this fast about its [wide] and its [tall] side, in radians a second, for so many [seconds]. */
    fun turn(wide: Float, tall: Float, seconds: Float) {
        // No hand is ever quite still.
        fun sure(it: Float) = sign(it) * (abs(it) - .04f).coerceAtLeast(0f)
        to = (to - Offset(sure(tall), sure(wide)) * (seconds / FULL)) * exp(-seconds / FORGETS)
        if (to.getDistance() > .02f) woken.trySend(Unit)
    }

    /** Follows the phone for as long as it moves. */
    suspend fun follow() {
        while (true) {
            woken.receive()
            glide()
        }
    }

    /** Goes back to where it looks straight on, or is there at once if nothing may move. */
    suspend fun rest() {
        to = Offset.Zero
        if (moving) glide() else at = Offset.Zero
    }

    private suspend fun glide() {
        var last = 0L
        do withFrameNanos { now ->
            // The further it goes, the harder it gets.
            val end = if (to.getDistance() < .02f) Offset.Zero else to / sqrt(1 + to.getDistanceSquared())
            if (last != 0L) at += (end - at) * (1 - exp(-(now - last) / 1e9f * 14))
            if (end == Offset.Zero && at.getDistance() < .004f) at = Offset.Zero
            last = now
        } while (at != Offset.Zero || to.getDistance() >= .02f)
    }

    companion object {
        /** So many radians are a lot, and after so many seconds most of it is forgotten. */
        private const val FULL = .2f
        private const val FORGETS = 2.4f

        fun sensor(context: Context): Sensor? = context.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    }
}

/** How far that is on the screen. Over a list or in the editor the photo stays as it is. */
val Stage.lean get() = tilt.at * (REACH * dp * (1 - max(paged, smooth(0f, .3f, motion.look), smooth(0f, .3f, motion.settings))))

private fun max(vararg all: Float) = all.max()

/** Asks the phone how it turns, but only while that is to be seen. */
@Composable
fun Tilting(tilt: Tilt, visit: Visit, choices: Choices, picture: Picture?, stage: Stage) {
    val view = LocalView.current
    val life by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    LaunchedEffect(picture) {
        snapshotFlow { picture?.near?.takeIf { choices.tilt } }.collectLatest { if (it != null) picture!!.bent.near = withContext(Dispatchers.Default) { it.relief() } }
    }
    LaunchedEffect(tilt, picture) {
        val sensors = view.context.getSystemService(SensorManager::class.java)
        snapshotFlow { choices.tilt && moving && life == Lifecycle.State.RESUMED && !visit.covered && picture?.bent?.near != null && stage.paged < 1 && !stage.motion.lookOpen && !stage.motion.settingsOpen }.collectLatest {
            val sensor = (if (it) Tilt.sensor(view.context) else null) ?: return@collectLatest tilt.rest()
            val hears = object : SensorEventListener {
                private var last = 0L
                override fun onSensorChanged(event: SensorEvent) {
                    val (x, y) = event.values
                    // It knows nothing of which way up the screen is.
                    val (wide, tall) = when (view.display?.rotation) {
                        Surface.ROTATION_90 -> -y to x
                        Surface.ROTATION_180 -> -x to -y
                        Surface.ROTATION_270 -> y to -x
                        else -> x to y
                    }
                    if (last != 0L) tilt.turn(wide, tall, ((event.timestamp - last) / 1e9f).coerceIn(0f, .1f))
                    last = event.timestamp
                }
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            }
            sensors.registerListener(hears, sensor, SensorManager.SENSOR_DELAY_GAME)
            try { tilt.follow() } finally { sensors.unregisterListener(hears) }
        }
    }
}

/** Draws a photo as it looks from a little to one side: what is nearer goes one way, and what is further the other. */
class Bent {
    private val shader = RuntimeShader(BENDS + BENT)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shaders = HashMap<Bitmap, BitmapShader>()
    private val matrix = Matrix()
    /** How near everything is, once that is known and wanted. */
    var near by mutableStateOf<Bitmap?>(null)

    /** Lays a copy of the photo, of any size, over all of [area]. */
    private fun lay(image: Bitmap, area: RectF) = shaders.getOrPut(image) {
        BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }
    }.apply {
        matrix.setRectToRect(RectF(0f, 0f, image.width.toFloat(), image.height.toFloat()), area, Matrix.ScaleToFit.FILL)
        setLocalMatrix(matrix)
    }

    /**
     * Fills [path], or all of [area], with this [image] of it, or with as much of that as is in [shape]. What stays in its place is as near as it [stands].
     * False if there is nothing to it, so that it can be drawn as always.
     */
    fun draw(scope: DrawScope, image: ImageBitmap, area: RectF, stage: Stage, stands: Float, alpha: Float, shape: Bitmap? = null, path: Path? = null, filter: ColorFilter? = null): Boolean {
        val near = near ?: return false
        if (stage.lean == Offset.Zero) return false
        // What is no longer there has no need of one.
        if (shaders.size > 8) shaders.clear()
        val photo = lay(image.asAndroidBitmap(), area)
        shader.setInputShader("photo", photo)
        shader.setInputShader("shape", if (shape == null) photo else lay(shape, area))
        shader.setFloatUniform("whole", if (shape == null) 1f else 0f)
        shader.bend(near, area, stage, stands)
        paint.shader = shader
        paint.alpha = (alpha * 255).roundToInt()
        paint.colorFilter = filter
        scope.drawContext.canvas.nativeCanvas.run { if (path == null) drawRect(area, paint) else drawPath(path, paint) }
        return true
    }
}

/** Tells a shader with [BENDS] in it from where to look at a photo that lies in this [area], when this is how [near] everything is. What stays in its place is as near as it [stands]. */
fun RuntimeShader.bend(near: Bitmap, area: RectF, stage: Stage, stands: Float) {
    setInputShader("relief", BitmapShader(near, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        filterMode = BitmapShader.FILTER_MODE_LINEAR
        setLocalMatrix(Matrix().apply { setRectToRect(RectF(0f, 0f, near.width.toFloat(), near.height.toFloat()), area, Matrix.ScaleToFit.FILL) })
    })
    stage.lean.let { setFloatUniform("lean", it.x, it.y) }
    setFloatUniform("stands", stands)
    setFloatUniform("area", area.left, area.top, area.right, area.bottom)
    setFloatUniform("rim", 5 * REACH * stage.dp)
}

/** Looks from the nearest to the furthest for the first thing that is seen here. At the rim nothing moves, for there is nothing beyond it. */
const val BENDS = """
uniform shader relief;
uniform float2 lean;
uniform float stands;
uniform float4 area;
uniform float rim;

float2 from(float2 p) {
    if (lean == float2(0)) return p;
    float2 by = lean * smoothstep(float2(0), float2(rim), min(p - area.xy, area.zw - p));
    float over = 1;
    float under = 1;
    float met = 0;
    for (int i = 1; i <= 12; i++) {
        if (met == 0) {
            under = 1 - float(i) / 12;
            if (relief.eval(p - by * (stands - under)).r >= under) met = 1; else over = under;
        }
    }
    for (int i = 0; i < 4; i++) {
        float mid = (over + under) / 2;
        if (relief.eval(p - by * (stands - mid)).r >= mid) under = mid; else over = mid;
    }
    return p - by * (stands - under);
}
"""

private const val BENT = """
uniform shader photo;
uniform shader shape;
uniform float whole;

half4 main(float2 p) {
    float2 at = from(p);
    return photo.eval(at) * max(whole, shape.eval(at).a);
}
"""
