package app.cautley

import android.os.PersistableBundle
import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.ClipData
import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.UserHandle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/**
 * Android tells only a service like this what is playing, and which notifications there are. It keeps how many each app has,
 * and of a Live Update, if those are wanted, what the home screen shows of it. Of who has written or called, if that is wanted, only that and when is written down.
 */
class Notices : NotificationListenerService() {
    private class Note(val owner: String, val group: String, val heads: Boolean, val number: Int)
    private val found = HashMap<String, Note>()
    /** In the order they came. */
    private val going = LinkedHashMap<String, Live>()
    private val asking = LinkedHashMap<String, Call>()
    private val codes = LinkedHashMap<String, Code>()
    /** With the phone's own badges off, only what an app says about each kind of notification counts. */
    private var badges = true

    override fun onListenerConnected() {
        running = this
        read()
    }

    private fun read() {
        badges = runCatching { Settings.Secure.getInt(contentResolver, "notification_badging", 1) }.getOrDefault(1) != 0
        clear()
        runCatching { activeNotifications }.getOrNull()?.forEach(::note)
        tell()
    }

    override fun onNotificationPosted(it: StatusBarNotification) {
        note(it)
        tell()
    }

    override fun onNotificationRemoved(it: StatusBarNotification, ranks: RankingMap?, why: Int) {
        // An app takes it away itself once it has been read there.
        if (why == REASON_CLICK || why == REASON_APP_CANCEL || why == REASON_APP_CANCEL_ALL) asking[it.key]?.let { cautley.errands.did(it.id) }
        super.onNotificationRemoved(it, ranks, why)
    }

    override fun onNotificationRemoved(it: StatusBarNotification) {
        found -= it.key
        going -= it.key
        asking -= it.key
        codes -= it.key
        tell()
    }

    override fun onListenerDisconnected() {
        running = null
        clear()
        tell()
    }

    private fun clear() {
        found.clear()
        going.clear()
        asking.clear()
        codes.clear()
    }

    private fun note(it: StatusBarNotification) {
        val live = if (cautley.choices.live) Live.of(it, this) else null
        if (live == null) going -= it.key else going[it.key] = live
        val rank = Ranking()
        val known = runCatching { currentRanking.getRanking(it.key, rank) }.getOrDefault(false)
        val code = if (cautley.choices.errands) Code.of(it) else null
        if (code == null) codes -= it.key else codes[it.key] = code
        // Whoever sends a code waits for no answer.
        val call = if (cautley.choices.errands && code == null) Call.of(it, rank.takeIf { known }) else null
        if (call == null || call.answered) asking -= it.key else asking[it.key] = call
        if (call != null) cautley.errands.run { if (call.answered) did(call.id, call.at) else came(call.id, call.at) }
        val counts = it.isClearable && (!known || if (badges) rank.canShowBadge() else rank.channel?.canShowBadge() != false)
        if (!counts) return Unit.also { _ -> found -= it.key }
        val heads = it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0
        found[it.key] = Note(owner(it.packageName, it.user), it.groupKey, heads, it.notification.number.coerceAtLeast(1))
    }

    private fun tell() {
        // The head of a group only counts if it came alone.
        val groups = found.values.filter { !it.heads }.map(Note::group).toSet()
        waiting = found.values.filter { !it.heads || it.group !in groups }.groupBy(Note::owner, Note::number).mapValues { it.value.sum() }
        lives = going.values.toList()
        calls = asking.values.toList()
        code = codes.values.maxByOrNull(Code::at)
    }

    companion object {
        /** How many there are, by [owner]. */
        var waiting by mutableStateOf(emptyMap<String, Int>())
            private set
        /** What is going on right now, whichever app says so. */
        var lives by mutableStateOf(emptyList<Live>())
            private set
        /** Who is waiting for an answer. */
        var calls by mutableStateOf(emptyList<Call>())
            private set
        /** The last one that came in, until it has been copied. */
        var code by mutableStateOf<Code?>(null)
            private set
        private var running: Notices? = null
        val bound get() = running != null
        private var shaken = false

        /** Looks at all of them again, after what is wanted has changed. */
        fun again() = running?.read() ?: Unit

        /** Android shows what was copied, but not this. */
        fun copy(context: Context, code: Code) {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, code.number).apply {
                description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
            })
            running?.run {
                codes -= code.key
                tell()
            }
        }

        /** Opens what the notification of this [call] does, which is then dealt with. */
        fun open(context: Context, call: Call) = call.open?.open(context) == true && true.also { runCatching { running?.cancelNotification(call.key) } }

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
        /** Android starts it a moment after it has been allowed, and after we have started ourselves. */
        fun allowed(context: Context) = allowed || Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').any { ComponentName.unflattenFromString(it) == ComponentName(context, Lock::class.java) }
        fun now() = running?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
    }
}
