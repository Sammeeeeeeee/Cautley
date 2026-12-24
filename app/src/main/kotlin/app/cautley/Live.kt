package app.cautley

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What Android calls a Live Update: a ride on its way, a timer, the next turn. Its app says when it is over. */
class Live(
    val key: String, val owner: String,
    /** The few letters Android has room for in the status bar, or else when it is [due]. */
    private val short: String?, private val due: Long, val title: String,
    val sign: Icon?, private val to: PendingIntent?,
) {
    fun first(context: Context, now: Long) = short ?: due.takeIf { it > now }?.let(context::at)

    fun open() {
        if (there) runCatching { to?.send(ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE).toBundle()) }
    }

    companion object {
        /** Android 16 brought them. */
        val there get() = Build.VERSION.SDK_INT >= 36

        fun of(it: StatusBarNotification): Live? = it.notification.run {
            if (Build.VERSION.SDK_INT < 36 || flags and Notification.FLAG_PROMOTED_ONGOING == 0) return null
            val title = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT).firstNotNullOfOrNull { extras.getCharSequence(it)?.trim()?.ifEmpty { null } } ?: return null
            Live(it.key, Notices.owner(it.packageName, it.user), shortCriticalText?.trim()?.ifEmpty { null }, `when`, "$title", smallIcon, contentIntent)
        }
    }
}

/** What is going on right now, except in apps that are hidden or locked. */
val Apps.lives: List<Live> get() {
    if (!sure) return emptyList()
    val quiet = away.let { away -> (all + hidden).filter { it.id in away }.map(App::owner) }
    return Notices.lives.filter { it.owner !in quiet }
}

/** A sign that another app draws. Only its shape counts: it gets our colour. It stays the same for the same [key]. */
@Composable
fun rememberSign(icon: Icon?, key: Any?): ImageBitmap? {
    val context = LocalContext.current
    val sign by produceState<ImageBitmap?>(null, key) {
        value = withContext(Dispatchers.IO) { runCatching { icon?.loadDrawable(context)?.toBitmap(SHARP, SHARP)?.asImageBitmap() }.getOrNull() }
    }
    return sign
}

private const val SHARP = 96

fun DrawScope.sign(image: ImageBitmap, side: Float, colour: Color, at: Offset = center) = withTransform({
    translate(at.x - side / 2, at.y - side / 2)
    scale(side / image.width, side / image.height, Offset.Zero)
}) { drawImage(image, colorFilter = ColorFilter.tint(colour), filterQuality = FilterQuality.Medium) }
