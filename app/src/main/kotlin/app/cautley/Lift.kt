package app.cautley

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** An icon held long enough jumps off its place, and stays up until it is let go. */
class Lift(private val scope: CoroutineScope) {
    var app by mutableStateOf<App?>(null)
        private set
    private val up = Animatable(0f)
    private val lean = Animatable(0f)

    fun size(app: App) = if (app.id == this.app?.id) 1 + .2f * up.value else 1f
    /** How far above its place, as a part of its size. */
    fun hop(app: App) = if (app.id == this.app?.id) .12f * up.value else 0f
    /** In degrees. */
    fun turn(app: App) = if (app.id == this.app?.id) lean.value else 0f

    fun pop(app: App) {
        this.app = app
        // From a little below its place, where the finger pressed it.
        scope.launch { up.snapTo(-.5f); up.animateTo(1f, spring(.3f, 520f), 9f) }
        scope.launch { lean.animateTo(0f, spring(.16f, 900f), 190f) }
    }

    fun let() {
        val app = app ?: return
        scope.launch {
            up.animateTo(0f, spring(.42f, 480f))
            if (this@Lift.app === app) this@Lift.app = null
        }
    }
}
