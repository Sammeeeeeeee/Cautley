package app.cautley

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.content.Intent
import android.os.UserHandle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Android tells only a service like this what is playing, and how many notifications each app has. It keeps the number and nothing else. */
class Notices : NotificationListenerService() {
    private val found = HashMap<String, Pair<String, Int>>()

    override fun onListenerConnected() {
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
        found.clear()
        tell()
    }

    private fun note(it: StatusBarNotification) {
        val rank = Ranking()
        val counts = it.isClearable && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
            currentRanking.getRanking(it.key, rank) && rank.canShowBadge()
        if (counts) found[it.key] = owner(it.packageName, it.user) to it.notification.number.coerceAtLeast(1) else found -= it.key
    }

    private fun tell() {
        waiting = found.values.groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }
    }

    companion object {
        /** How many there are, by [owner]. */
        var waiting by mutableStateOf(emptyMap<String, Int>())
            private set

        fun owner(app: String, user: UserHandle) = app + user.hashCode()
    }
}

/** The one way to turn the screen off that still lets a fingerprint turn it back on. It watches nothing. */
class Lock : AccessibilityService() {
    override fun onServiceConnected() {
        running = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        running = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    companion object {
        private var running by mutableStateOf<Lock?>(null)
        val allowed get() = running != null
        fun now() = running?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
    }
}
