package app.cautley

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.os.Process
import android.os.UserHandle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/** Android tells only a service like this what is playing, and how many notifications each app has. It keeps the number and nothing else. */
class Notices : NotificationListenerService() {
    private class Note(val owner: String, val group: String, val heads: Boolean, val number: Int)
    private val found = HashMap<String, Note>()
    /** With the phone's own badges off, only what an app says about each kind of notification counts. */
    private var badges = true

    override fun onListenerConnected() {
        bound = true
        badges = runCatching { Settings.Secure.getInt(contentResolver, "notification_badging", 1) }.getOrDefault(1) != 0
        found.clear()
        runCatching { activeNotifications }.getOrNull()?.forEach(::note)
        tell()
    }

    override fun onNotificationPosted(it: StatusBarNotification) {
        note(it)
        tell()
    }

    override fun onNotificationRemoved(it: StatusBarNotification) {
        found -= it.key
        tell()
    }

    override fun onListenerDisconnected() {
        bound = false
        found.clear()
        tell()
    }

    private fun note(it: StatusBarNotification) {
        val rank = Ranking()
        val known = runCatching { currentRanking.getRanking(it.key, rank) }.getOrDefault(false)
        val counts = it.isClearable && (!known || if (badges) rank.canShowBadge() else rank.channel?.canShowBadge() != false)
        if (!counts) return Unit.also { _ -> found -= it.key }
        val heads = it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0
        found[it.key] = Note(owner(it.packageName, it.user), it.groupKey, heads, it.notification.number.coerceAtLeast(1))
    }

    private fun tell() {
        // The head of a group only counts if it came alone.
        val groups = found.values.filter { !it.heads }.map(Note::group).toSet()
        waiting = found.values.filter { !it.heads || it.group !in groups }.groupBy(Note::owner, Note::number).mapValues { it.value.sum() }
    }

    companion object {
        /** How many there are, by [owner]. */
        var waiting by mutableStateOf(emptyMap<String, Int>())
            private set
        var bound = false
            private set
        private var shaken = false

        fun owner(app: String, user: UserHandle) = app + user.hashCode()

        /** After an update Android may leave a listener it still allows without a connection. Off and on again brings it back. */
        suspend fun wake(context: Context) {
            delay(3000)
            if (bound || shaken) return
            shaken = true
            val name = ComponentName(context, Notices::class.java)
            requestRebind(name)
            delay(4000)
            if (!bound) for (state in listOf(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.COMPONENT_ENABLED_STATE_ENABLED))
                context.packageManager.setComponentEnabledSetting(name, state, PackageManager.DONT_KILL_APP)
        }
    }
}

/** The one way to turn the screen off that still lets a fingerprint turn it back on. It only watches which app is open if Privacy display is on. */
class Lock : AccessibilityService() {
    private var front = ""
    private var blind: View? = null

    override fun onServiceConnected() {
        running = this
        look()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        running = null
        cover(false)
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val name = event?.packageName?.toString() ?: return
        // The keyboard and the notifications only come up over an app.
        if (Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty().startsWith("$name/")) return
        if (name != packageName && launcher.getActivityList(name, Process.myUserHandle()).isEmpty()) return
        front = name
        look()
    }

    override fun onInterrupt() = Unit

    private val launcher by lazy { getSystemService(LauncherApps::class.java) }

    private fun look() {
        val choices = Choices(this)
        val watch = Blinds.there && choices.blinds
        if (!watch) front = ""
        val events = if (watch) AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED else 0
        serviceInfo?.takeIf { it.eventTypes != events }?.let { serviceInfo = it.apply { eventTypes = events } }
        cover(watch && (pages > 0 || choices.hidden.any { it.startsWith("$front/") } || launcher.locked(front) == true))
    }

    private fun cover(on: Boolean) {
        if (on == (blind != null)) return
        val windows = getSystemService(WindowManager::class.java)
        blind?.let {
            Blinds.up(it)
            windows.removeView(it)
        }
        blind = if (!on) null else object : View(this) {
            override fun onSizeChanged(wide: Int, tall: Int, was: Int, high: Int) = Blinds.down(this)
        }.also {
            val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            windows.addView(it, WindowManager.LayoutParams(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT).apply {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            })
        }
    }

    companion object {
        private var running by mutableStateOf<Lock?>(null)
        val allowed get() = running != null
        fun now() = running?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true

        /** How much there is in Cautley itself that Privacy display is for. */
        var pages = 0
            set(value) {
                field = value
                running?.look()
            }
    }
}
