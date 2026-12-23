package app.cautley

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.view.accessibility.AccessibilityEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Android only shows what is playing to apps that may read notifications. This one reads none. */
class Ears : NotificationListenerService()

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
