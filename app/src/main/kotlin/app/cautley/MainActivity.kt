package app.cautley

import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val apps by lazy { Apps(applicationContext) }
    private var now by mutableLongStateOf(System.currentTimeMillis())
    private var visits by mutableIntStateOf(0)
    private var isHome by mutableStateOf(true)
    private var loading: Job? = null
    private var unwatch = {}

    private val clock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            now = System.currentTimeMillis()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        unwatch = apps.watch(::load)
        setContent { Launcher(apps, now, visits, isHome) }
    }

    override fun onStart() {
        super.onStart()
        now = System.currentTimeMillis()
        val ticks = IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        registerReceiver(clock, ticks)
        load()
    }

    override fun onResume() {
        super.onResume()
        isHome = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)
    }

    override fun onStop() {
        unregisterReceiver(clock)
        visits++
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        visits++
    }

    override fun onDestroy() {
        unwatch()
        super.onDestroy()
    }

    private fun load() {
        loading?.cancel()
        loading = lifecycleScope.launch { apps.refresh() }
    }
}
