package app.cautley.tester

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.TextView

/** Sends each kind of Live Update there is, and a code, to see what the launcher makes of it. */
class Main : Activity() {
    private val notes by lazy { getSystemService(NotificationManager::class.java) }
    private val says by lazy { TextView(this) }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        notes.createNotificationChannel(NotificationChannel("live", "Live updates", NotificationManager.IMPORTANCE_DEFAULT))
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        val all = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        fun button(name: String, does: () -> Unit) = all.addView(Button(this).apply { text = name; isAllCaps = false; setOnClickListener { does() } })
        for (it in Kind.entries) button("Start ${it.says}") { send(it) }
        button("Stop all") { notes.cancelAll(); says.text = "" }
        all.addView(says)
        setContentView(all)
        asked(intent)
    }

    override fun onNewIntent(it: Intent) {
        super.onNewIntent(it)
        asked(it)
    }

    private fun asked(it: Intent) = it.getStringExtra("send")?.let { name -> send(Kind.valueOf(name)) }

    private fun send(kind: Kind) {
        notes.notify(kind.ordinal, note(kind))
        says.postDelayed({
            val marked = notes.activeNotifications.find { it.id == kind.ordinal }?.run { notification.flags and Notification.FLAG_PROMOTED_ONGOING != 0 }
            says.text = when (marked) {
                null -> "Allow notifications first"
                true -> "Your phone marks the ${kind.says} as a Live Update"
                false -> "Your phone does not mark the ${kind.says} as a Live Update"
            }
        }, 1000)
    }

    private fun note(kind: Kind): Notification = Notification.Builder(this, "live").setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setOngoing(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, Main::class.java), PendingIntent.FLAG_IMMUTABLE)).apply {
            val ask = Bundle().apply { putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true) }
            when (kind) {
                Kind.Timer -> addExtras(ask).setContentTitle("Timer").setUsesChronometer(true).setChronometerCountDown(true).setShowWhen(true).setWhen(System.currentTimeMillis() + LONG)
                Kind.Delivery -> addExtras(ask).setContentTitle("Delivery").setShortCriticalText("5 min").setStyle(Notification.ProgressStyle().addProgressSegment(Notification.ProgressStyle.Segment(100)).setProgress(60))
                Kind.Code -> setOngoing(false).setCategory(Notification.CATEGORY_MESSAGE).setContentTitle("Bank").setContentText("Your verification code is 482913")
                // What Samsung's clock sends, as far as anybody outside Samsung knows.
                Kind.Samsung -> setContentTitle("Timer").addAction(Notification.Action.Builder(null, "Pause", null).build()).addExtras(Bundle().apply {
                    putInt("android.ongoingActivityNoti.style", 1)
                    putParcelable("android.ongoingActivityNoti.chronometerRemoteView", RemoteViews(packageName, R.layout.time).apply {
                        setChronometer(R.id.time, SystemClock.elapsedRealtime() + LONG, null, true)
                        setChronometerCountDown(R.id.time, true)
                    })
                })
            }
        }.build()

    private enum class Kind(val says: String) { Timer("timer"), Delivery("delivery"), Samsung("Samsung timer"), Code("code") }
}

/** Five minutes. */
private const val LONG = 300_000L
