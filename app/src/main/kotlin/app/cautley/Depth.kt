package app.cautley

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import com.google.android.gms.common.GoogleApiAvailabilityLight
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.roundToInt

/** What stands out from a photo: its [shape], and the part of the photo that [box] is, from 0 to 1 each way. */
class Subject(val shape: Bitmap, val box: Rect) {
    /** Where it is when the [photo] covers this much. */
    fun on(width: Float, height: Float, photo: Size): RectF {
        val by = max(width / photo.width, height / photo.height)
        val left = (width - photo.width * by) / 2
        val top = (height - photo.height * by) / 2
        return RectF(left + box.left * photo.width * by, top + box.top * photo.height * by, left + box.right * photo.width * by, top + box.bottom * photo.height * by)
    }
}

/** Which lines of the clock can go behind the subject, or [why] none can. */
class Depth(val lines: Set<Int>, val why: String?) {
    companion object {
        val Looking = Depth(emptySet(), "Still looking at this photo")
        val NoSubject = Depth(emptySet(), "No clear subject in this photo")
        val NoPhoto = Depth(emptySet(), "Choose a wallpaper here first")
        val Unseen = Depth(emptySet(), "The photo has to be in view")
        val Never = Depth(emptySet(), "This needs Google Play services")
        val Apart = Depth(emptySet(), "The subject is not near the clock")
        val Hidden = Depth(emptySet(), "This photo would hide the time")
    }
}

/** What came of looking for a subject. */
enum class Search { Looking, Found, Nothing, Impossible }

@Composable
fun depth(now: Long, choices: Choices, picture: Picture?, stage: Stage): Depth {
    val context = LocalContext.current
    val face = choices.face
    val subject = picture?.subject
    val cut = choices.cut(context)
    // Only words take up another place every minute.
    val minute = if (face == Face.Words || face == Face.Sun) now else 0
    val wanted = choices.behind || stage.motion.lookOpen
    val judged by produceState<Depth?>(null, wanted, subject, face, cut, minute, choices.seconds, choices.day, stage.size, stage.statusBar, stage.navigationBar) {
        value = if (!wanted || subject == null || stage.size.height == 0f) null
        else withContext(Dispatchers.Default) { judge(subject, picture.sharp?.run { Size(width.toFloat(), height.toFloat()) } ?: Size.Zero, face, cut, stage) }
    }
    return when {
        picture?.sharp == null -> Depth.NoPhoto
        choices.bare(picture) -> Depth.Unseen
        picture.search == Search.Impossible -> Depth.Never
        picture.search == Search.Nothing -> Depth.NoSubject
        else -> judged ?: Depth.Looking
    }
}

/**
 * A line goes behind only if no digit, wherever it may stand in that line, would lose more than [MOST] of itself.
 * So whether it does never changes with the time.
 */
private fun judge(subject: Subject, photo: Size, face: Face, cut: Cut, stage: Stage): Depth {
    val form = stage.form
    val by = 1 / 8f
    val wide = (stage.size.width * by).roundToInt()
    val tall = (stage.size.height * by).roundToInt()
    val matrix = Matrix()
    val area = subject.on(wide.toFloat(), tall.toFloat(), photo)
    val seen = createBitmap(wide, tall, Bitmap.Config.ALPHA_8)
    val canvas = Canvas(seen)
    canvas.drawBitmap(subject.shape, null, area, Paint(Paint.FILTER_BITMAP_FLAG))
    val pixels = ByteBuffer.allocate(seen.rowBytes * tall)
    fun read(): ByteArray = pixels.apply { rewind() }.also(seen::copyPixelsToBuffer).array()
    val mask = read().copyOf()

    val foot = stage.dockY - 8 * stage.dp
    val fits = if (face == Face.Corner) 1f else stage.fits(foot)
    val path = Path()
    val paint = Paint()
    fun hidden(mark: Mark, says: String, shape: Path?): Float {
        cut.lay(mark, says, shape, Offset(stage.size.width / 2 + mark.at.x * fits, foot + mark.at.y * fits), fits, matrix, path)
        path.transform(Matrix().apply { setScale(by, by) })
        seen.eraseColor(0)
        canvas.drawPath(path, paint)
        val ink = read()
        var whole = 0
        var gone = 0
        for (i in ink.indices) if (ink[i] < 0) {
            whole++
            if (mask[i] < 0) gone++
        }
        return if (whole == 0) 0f else gone / whole.toFloat()
    }

    val worst = form.places.groupBy(Mark::line) { mark ->
        val says = mark.says
        when {
            // The middle of the dial is where its hands are.
            says == DIAL -> hidden(mark, says, Path().apply { addCircle(0f, -.5f, .4f, Path.Direction.CW) }) * 1.8f
            says == SUN || says == MOON -> hidden(mark, says, Path().apply { addCircle(0f, -.5f, .5f, Path.Direction.CW) })
            // Small letters, and words that change every second, stay in front.
            says == SPELT || mark.shape != null -> 1f
            says == TENS || says == ONES || says.length == 1 -> ('0'..'9').maxOf { hidden(mark, it.toString(), null) }
            else -> hidden(mark, says, null)
        }
    }.mapValues { it.value.max() }
    val lines = worst.filterValues { it in .01f..MOST }.keys
    return when {
        lines.isNotEmpty() -> Depth(lines, null)
        worst.values.all { it < .01f } -> Depth.Apart
        else -> Depth.Hidden
    }
}

/** How much of a digit may be hidden and still be read. */
private const val MOST = .65f

/** Finds the subject of a photo, on the phone itself. What it finds is kept in [file], so each photo is looked at once. */
class Finder(private val context: Context) {
    private val segmenter: SubjectSegmenter by lazy {
        MlKit.initialize(context)
        SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build())
    }

    /** Null while the phone has not fetched what this takes. */
    suspend fun find(photo: Bitmap, file: File): Pair<Search, Subject?>? {
        kept(file)?.let { return it }
        if (GoogleApiAvailabilityLight.getInstance().isGooglePlayServicesAvailable(context) != 0) return Search.Impossible to null
        val confidence = runCatching {
            if (!ready()) return null
            val by = max(LEAST / photo.width, LEAST / photo.height).coerceAtMost(1f)
            val small = photo.scale((photo.width * by).roundToInt(), (photo.height * by).roundToInt()).let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }
            val mask = segmenter.process(InputImage.fromBitmap(small, 0)).await().foregroundConfidenceMask ?: return null
            FloatArray(small.width * small.height).also { mask.rewind(); mask.get(it) } to small.width
        }.getOrNull() ?: return null
        val shape = subject(confidence.first, confidence.second)
        keep(shape, file)
        return kept(file)
    }

    private suspend fun ready(): Boolean {
        val installer = ModuleInstall.getClient(context)
        if (installer.areModulesAvailable(segmenter).await().areModulesAvailable()) return true
        val done = CompletableDeferred<Boolean>()
        val listener = InstallStatusListener {
            when (it.installState) {
                InstallState.STATE_COMPLETED -> done.complete(true)
                InstallState.STATE_FAILED, InstallState.STATE_CANCELED -> done.complete(false)
            }
        }
        try {
            val asked = installer.installModules(ModuleInstallRequest.newBuilder().addApi(segmenter).setListener(listener).build()).await()
            return asked.areModulesAlreadyInstalled() || withTimeoutOrNull(120_000) { done.await() } == true
        } finally {
            installer.unregisterListener(listener)
        }
    }

    /** Its first line says where in the photo it is. An empty file means there was nothing to find. */
    fun keep(found: Subject?, file: File) = file.outputStream().use { out ->
        if (found == null) return@use
        out.write(found.box.run { "$left $top $right $bottom\n" }.toByteArray())
        found.shape.compress(Bitmap.CompressFormat.PNG, 100, out)
    }

    private fun kept(file: File): Pair<Search, Subject?>? = runCatching {
        if (!file.exists()) return null
        val bytes = file.readBytes()
        if (bytes.isEmpty()) return Search.Nothing to null
        val end = bytes.indexOf('\n'.code.toByte())
        val (left, top, right, bottom) = String(bytes, 0, end).split(' ').map(String::toFloat)
        Search.Found to Subject(BitmapFactory.decodeByteArray(bytes, end + 1, bytes.size - end - 1), Rect(left, top, right, bottom))
    }.getOrNull()

    private companion object {
        /** The least that it can find a clean edge in. */
        const val LEAST = 640f
    }
}

/** Cuts the subject out of how sure the phone is of each pixel. Null if it is not sure enough of enough of them. */
fun subject(sure: FloatArray, wide: Int): Subject? {
    val tall = sure.size / wide
    var some = 0
    var unsure = 0
    var left = wide
    var top = tall
    var right = -1
    var bottom = -1
    val pixels = IntArray(sure.size) { i ->
        val it = sure[i]
        if (it > .2f) some++
        if (it > .2f && it < .8f) unsure++
        val alpha = (smooth(.35f, .65f, it) * 255).roundToInt()
        if (alpha > 0) {
            left = minOf(left, i % wide)
            right = maxOf(right, i % wide)
            top = minOf(top, i / wide)
            bottom = maxOf(bottom, i / wide)
        }
        alpha shl 24
    }
    if (right < left || some < sure.size * .01f || unsure >= some * .4f) return null
    val shape = createBitmap(right - left + 1, bottom - top + 1)
    shape.setPixels(pixels, top * wide + left, wide, 0, 0, shape.width, shape.height)
    return Subject(shape, Rect(left / wide.toFloat(), top / tall.toFloat(), (right + 1) / wide.toFloat(), (bottom + 1) / tall.toFloat()))
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { waiting ->
    addOnSuccessListener { waiting.resume(it) }
    addOnFailureListener { waiting.resumeWithException(it) }
    addOnCanceledListener { waiting.cancel() }
}
