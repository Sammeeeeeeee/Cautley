package app.cautley

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.repeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/** An icon or a pill held long enough jumps off its place, and wobbles there until it is let go, or to save the battery only for a moment. */
class Lift(private val scope: CoroutineScope) {
    /** The id of what is held. */
    var held by mutableStateOf<String?>(null)
        private set
    private val up = Animatable(0f)
    /** How far it leans to each side, in degrees, and how much of the way there and back is behind it. */
    private val lean = Animatable(0f)
    private val swing = Animatable(0f)
    private var swinging: Job? = null

    fun up(id: String) = if (id == held) up.value else 0f
    fun size(app: App) = 1 + .2f * up(app.id)
    /** How far above its place, as a part of its size. */
    fun hop(app: App) = .12f * up(app.id)
    /** In degrees. */
    fun turn(id: String) = if (id == held) lean.value * sin(swing.value * 2 * PI.toFloat()) else 0f

    fun pop(id: String) {
        held = id
        // From a little below its place, where the finger pressed it.
        scope.launch { up.snapTo(-.5f); up.animateTo(1f, spring(.3f, 520f), 9f) }
        scope.launch { lean.snapTo(6.5f); lean.animateTo(if (Thrift.on) 0f else 2.4f, tween(700)) }
        swinging?.cancel()
        swinging = scope.launch {
            swing.snapTo(0f)
            val wobble = tween<Float>(230, easing = LinearEasing)
            // Otherwise it only ends on a phone that wants nothing to move.
            swing.animateTo(1f, if (Thrift.on) repeatable(3, wobble) else infiniteRepeatable(wobble))
            swing.snapTo(0f)
        }
    }

    fun let() {
        val id = held ?: return
        scope.launch { lean.animateTo(0f, spring(1f, 300f)) }
        scope.launch {
            up.animateTo(0f, spring(.42f, 480f))
            if (held != id) return@launch
            held = null
            swinging?.cancel()
        }
    }
}
