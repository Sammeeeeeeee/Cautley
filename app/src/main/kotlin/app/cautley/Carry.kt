package app.cautley

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** An icon on its way along the dock, and the others making room for it. */
class Carry(private val scope: CoroutineScope, private val stage: Stage, private val apps: Apps, private val lift: Lift, private val feel: Feel) {
    var app by mutableStateOf<App?>(null)
        private set
    private var from = 0
    private var over = 0
    private var hand = Offset.Zero
    private val away = Animatable(Offset.Zero, Offset.VectorConverter)
    /** How many places each of the others has moved over. */
    private val aside = List(TOP) { Animatable(0f) }

    fun at(i: Int, app: App) = if (app === this.app) away.value else Offset(aside[i].value * stage.pitch, 0f)

    fun lift(app: App) {
        this.app = app
        from = apps.dock.indexOf(app)
        over = from
        hand = Offset.Zero
        scope.launch { away.snapTo(hand) }
    }

    fun move(by: Offset) {
        hand += by
        val to = hand
        scope.launch { away.snapTo(to) }
        val now = (from + hand.x / stage.pitch).roundToInt().coerceIn(apps.dock.indices)
        if (now == over) return
        over = now
        feel.step()
        for (i in aside.indices) if (i != from) scope.launch {
            aside[i].animateTo(if (i in (from + 1)..over) -1f else if (i in over..<from) 1f else 0f, spring(.7f, 420f))
        }
    }

    fun drop() {
        val app = app ?: return
        val stood = apps.dock.withIndex().associate { (i, it) -> it to i + aside[i].value }
        apps.place(app, over)
        lift.let()
        feel.land()
        scope.launch {
            apps.dock.forEachIndexed { i, it -> aside[i].snapTo(if (it === app) 0f else (stood[it] ?: i.toFloat()) - i) }
            aside.forEach { launch { it.animateTo(0f, spring(.7f, 420f)) } }
            away.snapTo(hand - Offset((over - from) * stage.pitch, 0f))
            away.animateTo(Offset.Zero, spring(.62f, 380f))
            this@Carry.app = null
        }
    }
}
