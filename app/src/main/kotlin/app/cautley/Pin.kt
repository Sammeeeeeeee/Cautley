package app.cautley

import android.app.Activity
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Bundle

/** Another app asks for its widget to be added. It is shown on the widget page, where one tap adds it. */
class Pin : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val asked = getSystemService(LauncherApps::class.java).getPinItemRequest(intent)
        if (asked?.isValid == true && asked.getAppWidgetProviderInfo(this) != null) {
            Widgets.asked = asked
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }
}
