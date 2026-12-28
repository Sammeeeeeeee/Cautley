package app.cautley

import android.app.AlarmManager
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserHandle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val Configuration.dark get() = uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

/** What the home screen needs to know about coming and going. */
class Visit {
    var now by mutableLongStateOf(System.currentTimeMillis())
    var isHome by mutableStateOf(true)
    /** Counted each time it comes into view, goes out of view, and is asked for by the home gesture. */
    var arrivals by mutableIntStateOf(0)
    var leavings by mutableIntStateOf(0)
    /** Whether a photo is being picked in another app, however long that takes. */
    var picking = false
    /** What the tick has set off. */
    var keeping: Job? = null
    var calls by mutableIntStateOf(0)
    var forgets by mutableIntStateOf(0)
    /** Whether it was already in front when last asked for. */
    var already = false
    /** Something of the phone's own lies over it, such as the notification panel. */
    var covered by mutableStateOf(false)
    /** An app has been opened from here, and nobody has been back since. */
    var gone = false
    /** The app was opened from the list or the alphabet, which stay as they were: going back leads there. Coming home does not. */
    var kept = false
    var deep = { false }
    /** When it last came into view, and was last asked for. */
    var since = 0L
    var called = 0L
    /** Where an app's icon is on the home screen, if it has one there. */
    var where: (ComponentName, UserHandle) -> Rect? = { _, _ -> null }
    /** What the weather does there. */
    val air = Air()
}

class MainActivity : ComponentActivity() {
    private val choices by lazy { cautley.choices }
    private val apps by lazy { Apps(applicationContext, choices) }
    private val pictures by lazy { cautley.pictures }
    private val music by lazy { Music(applicationContext, lifecycleScope) }
    private lateinit var widgets: Widgets
    private val visit = Visit()
    private var loading: Job? = null
    private var unwatch = {}
    private var unhear = {}
    private var left = 0L
    private var stopped = 0L

    private val clock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) thrift() else visit.now = System.currentTimeMillis()
        }
    }

    private val dark get() = resources.configuration.dark

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android remembers this itself, but not on a new phone.
        if (choices.shade != Shade.Auto) choices.shade.fall(this)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        widgets = Widgets(this, choices)
        unwatch = apps.watch(::load)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { apps.follow() } }
        choices.settle(false)
        lifecycleScope.launch { pictures.load(dark) }
        unhear = music.watch()
        cautley.looks.publish()
        val feel = Feel(applicationContext)
        // All of it is drawn from left to right, so what can be touched has to lie that way too, whatever the language.
        setContent { CompositionLocalProvider(LocalFeel provides feel, LocalLayoutDirection provides LayoutDirection.Ltr) { Launcher(apps, choices, pictures, music, widgets, visit) } }
    }

    override fun onStart() {
        super.onStart()
        thrift()
        visit.now = System.currentTimeMillis()
        visit.since = SystemClock.uptimeMillis()
        // After a while nobody remembers where they were.
        if (visit.kept && !visit.picking && SystemClock.elapsedRealtime() - stopped > MEMORY) visit.forgets++
        val ticks = IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        registerReceiver(clock, ticks)
        widgets.start()
        music.start()
        visit.arrivals++
        apps.arrive()
        cautley.seen = ::load
        load()
        if (!Notices.bound && music.allowed) lifecycleScope.launch { Notices.wake(applicationContext) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        visit.covered = !hasFocus
        if (hasFocus) visit.gone = false else left = SystemClock.uptimeMillis()
    }

    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        visit.gone = true
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun onResume() {
        super.onResume()
        visit.isHome = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
    }

    override fun onStop() {
        unregisterReceiver(clock)
        widgets.stop()
        music.stop()
        stopped = SystemClock.elapsedRealtime()
        visit.kept = visit.gone && visit.deep()
        visit.leavings++
        cautley.seen = null
        val (dark, kept) = dark to visit.kept
        cautley.work.launch {
            visit.keeping?.join()
            if (!kept) pictures.drop()
            pictures.share(dark)
        }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!intent.hasCategory(Intent.CATEGORY_HOME)) return
        answer(intent, visit.where)
        // The gesture takes the focus as the finger sets off, and only asks for home once it lifts.
        visit.already = !visit.gone && (hasWindowFocus() || SystemClock.uptimeMillis() - left < GESTURE)
        visit.gone = false
        visit.called = SystemClock.uptimeMillis()
        visit.calls++
    }

    @Deprecated("Widgets still answer this way")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        widgets.result(requestCode, resultCode)
    }

    override fun onDestroy() {
        unwatch()
        unhear()
        super.onDestroy()
    }

    private fun thrift() {
        Thrift.look(this)
        if (Build.VERSION.SDK_INT >= 35 && window.frameRateBoostOnTouchEnabled == Thrift.on) window.frameRateBoostOnTouchEnabled = !Thrift.on
    }

    /** While nobody looks it waits until no more apps come or go: a night of updates is then one change. */
    private fun load() {
        loading?.cancel()
        loading = lifecycleScope.launch {
            if (cautley.seen == null) delay(QUIET)
            apps.refresh()
        }
    }

    private companion object {
        const val GESTURE = 1500
        const val MEMORY = 120_000
        const val QUIET = 60_000L
    }
}
