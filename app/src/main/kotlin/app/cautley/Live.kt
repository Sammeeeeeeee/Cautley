package app.cautley

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.text.format.DateUtils
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.RemoteViews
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
import androidx.core.view.children
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What Android calls a Live Update: a ride on its way, a timer, the next turn. Its app says when it is over. */
class Live(
    val key: String, val owner: String,
    /** The few letters Android has room for in the status bar, or else when it is [due]. */
    private val short: String?, private val due: Long?, private val count: Count?, val title: String,
    val sign: Icon?, private val to: PendingIntent?,
) {
    @Composable
    fun first(now: Long): String? {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val counted by produceState(count?.said(), this) {
            if (count != null && ticks) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    value = count.said()
                    delay(count.next())
                }
            }
        }
        return short ?: if (count != null) counted else due?.takeIf { it > now }?.let(LocalContext.current::at)
    }

    /** Whether that changes by the second. */
    val ticks get() = short == null && count != null

    fun open() {
        if (there) runCatching { to?.send(ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE).toBundle()) }
    }

    companion object {
        /** Android 16 brought them. */
        val there get() = Build.VERSION.SDK_INT >= 36

        fun of(it: StatusBarNotification, context: Context): Live? = it.notification.run {
            if (Build.VERSION.SDK_INT < 36 || flags and Notification.FLAG_PROMOTED_ONGOING == 0 && !unmarked) return null
            fun said(vararg names: String) = names.firstNotNullOfOrNull { extras.getCharSequence(it)?.trim()?.ifEmpty { null } }?.toString()
            val title = said(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, SAMSUNG + "primaryInfo") ?: return null
            Live(it.key, Notices.owner(it.packageName, it.user), shortCriticalText?.trim()?.ifEmpty { null } ?: said(SAMSUNG + "chipExpandedText"), `when`.takeIf { it > System.currentTimeMillis() }, count(context), title, smallIcon, contentIntent)
        }
    }
}

/** Something that counts [down] to a time, or up from it. */
class Count(private val at: Long, private val down: Boolean) {
    private val passed get() = System.currentTimeMillis().let { if (down) at - it else it - at }
    fun said() = passed.takeIf { it >= 0 }?.let { DateUtils.formatElapsedTime(it / 1000) }
    /** How long that stays true. */
    fun next() = passed.mod(1000L).let { if (down) it + 1 else 1000 - it }
}

private const val SAMSUNG = "android.ongoingActivityNoti."

/**
 * Samsung has Live Updates of its own, such as its timer, and does not mark them. Nor those of others, unless that is allowed in the developer options.
 * The first Android 16 only marks those that ask for a colour, which the ones after it never do.
 */
private val Notification.unmarked get() = flags and Notification.FLAG_ONGOING_EVENT != 0 && flags and Notification.FLAG_GROUP_SUMMARY == 0 && (extras.containsKey(SAMSUNG + "style") ||
    extras.getBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING) && (Build.MANUFACTURER.equals("samsung", true) || Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.BAKLAVA_1))

private fun Notification.count(context: Context): Count? {
    if (extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)) return Count(`when`, extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
    // Samsung's counts in a view that does not tell whether it stands still. What can be paused or stopped does not.
    if (actions.orEmpty().none { RUNS.containsMatchIn(it.title ?: "") }) return null
    val view = runCatching { extras.getParcelable(SAMSUNG + "chronometerRemoteView", RemoteViews::class.java)?.apply(ContextThemeWrapper(context, android.R.style.Theme_DeviceDefault_DayNight), null) }.getOrNull()
    return view?.chronometer()?.run { (base - SystemClock.elapsedRealtime()).let { Count(System.currentTimeMillis() + it, isCountDown || it > 0) } }
}

private val RUNS = Regex("^(pau|sto)", RegexOption.IGNORE_CASE)

private fun View.chronometer(): Chronometer? = this as? Chronometer ?: (this as? ViewGroup)?.children?.firstNotNullOfOrNull { it.chronometer() }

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
