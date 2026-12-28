package app.cautley

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.launch

/** What the launcher does when another app says so. */
open class Orders : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Those that run plugins hand back what they were given, in a bundle. It may hold anything.
        @Suppress("DEPRECATION")
        val orders = runCatching {
            val said = intent.getBundleExtra(BUNDLE) ?: intent.extras ?: return
            said.keySet().associateWith { "${said.get(it)}" }
        }.getOrNull() ?: return
        val done: PendingResult? = goAsync()
        context.cautley.work.launch {
            runCatching { context.cautley.looks.obey(orders) }
            done?.finish()
        }
    }

    companion object {
        const val BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE"
        const val BLURB = "com.twofortyfouram.locale.intent.extra.BLURB"
    }
}

/** Where anyone may ask, if the person lets them. */
class Asked : Orders() {
    override fun onReceive(context: Context, intent: Intent) {
        if (context.cautley.choices.others) super.onReceive(context, intent)
    }
}

/** A shortcut can only open something, so this is what it opens. There is nothing to see. */
class Act : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        sendBroadcast(Intent(this, Orders::class.java).putExtras(intent))
        finish()
    }
}

/** Tasker and others like it show this, to choose what should happen. */
class Offers : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val offers = cautley.looks.all.map { it.name to ("look" to it.id) } + listOf(
            "Next wallpaper" to ("wallpaper" to "next"), "Random wallpaper" to ("wallpaper" to "random"),
            "Light mode" to ("shade" to "Light"), "Dark mode" to ("shade" to "Dark"), "Auto mode" to ("shade" to "Auto"),
        )
        setContent {
            val palette = colours(null, cautley.choices).page
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(Modifier.fillMaxSize().background(palette.ground)) {
                    Hall("Cautley", palette, ::finish) {
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = ending()) {
                            items(offers) { (name, order) -> Line(name, palette) { choose(name, order) } }
                        }
                    }
                }
            }
        }
    }

    private fun choose(name: String, order: Pair<String, String>) {
        // Whoever picks one here wants it to work.
        cautley.choices.others = true
        val bundle = Bundle().apply { putString(order.first, order.second) }
        setResult(RESULT_OK, Intent().putExtra(Orders.BUNDLE, bundle).putExtra(Orders.BLURB, name))
        finish()
    }
}
