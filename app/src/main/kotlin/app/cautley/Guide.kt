package app.cautley

import android.animation.ValueAnimator
import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.min

/** What a new user is shown on the home screen itself, one after another. Each waits until it has been done. */
enum class Lesson(val says: String, val done: Motion.() -> Boolean, val path: Stage.() -> Sweep) {
    Search("Swipe up to search", { listOpen }, { Sweep(size.width / 2, glass.top - 140 * dp, up = size.height * .34f) }),
    Letters("Swipe down the edge for A to Z", { lettersOpen }, { Sweep(size.width - 26 * dp, size.height * .26f, up = size.height * -.3f) }),
    Widgets("Swipe the dock for widgets", { cardOpen }, { Sweep(Offset(slot(3), dock), Offset(slot(1), dock)) }),
    App("Hold an app for options", { menuOpen }, { Sweep(seat(0)) }),
    Clock("Hold the clock to edit", { lookOpen }, { Sweep(clock.center) }),
    Settings("Hold an empty space for Settings", { settingsOpen }, { Sweep(Offset(size.width / 2, empty(statusBar + asking, clock.top, clock.bottom, glass.top))) }),
}

/** Where a finger comes down, and where it goes from there if it does not just stay. */
class Sweep(val from: Offset, val to: Offset? = null) {
    constructor(x: Float, y: Float, up: Float) : this(Offset(x, y), Offset(x, y - up))
}

/** The middle of whichever is the larger: from [top] down to something, or from under it down to [bottom]. */
private fun empty(top: Float, from: Float, to: Float, bottom: Float) = if (from - top > bottom - to) (top + from) / 2 else (to + bottom) / 2

/** With a screen reader on, a finger does other things. */
fun Context.canSwipe() = !getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled

/** Says what to do over the dock, and shows it where it is done. [rows] is how many apps the letter has. */
@Composable
fun Guide(lesson: Lesson, stage: Stage, rows: Int, typed: Boolean, touched: Boolean, next: () -> Unit) {
    val motion = stage.motion
    LaunchedEffect(lesson) {
        if (lesson == Lesson.Widgets) motion.moveCard(false)
        snapshotFlow { lesson.done(motion) }.dropWhile { it }.first { it }
        next()
    }
    val says = when {
        motion.listOpen -> "Swipe down to go home"
        motion.lettersOpen -> "Tap an empty space to go home"
        else -> lesson.says
    }
    var said by remember { mutableStateOf("") }
    val up = remember { Animatable(0f) }
    val at = remember { Animatable(0f) }
    LaunchedEffect(says, touched) {
        if (touched) return@LaunchedEffect
        if (said != says) {
            up.animateTo(0f, spring(1f, 900f))
            said = says
            delay(350)
        }
        up.animateTo(1f, spring(.62f, 500f))
    }
    val busy = touched || typed || motion.menuOpen || motion.lookOpen || motion.settingsOpen
    LaunchedEffect(said, busy) {
        at.snapTo(0f)
        if (busy || said.isEmpty()) return@LaunchedEffect
        delay(700)
        if (ValueAnimator.areAnimatorsEnabled()) repeat(3) {
            at.snapTo(0f)
            at.animateTo(1f, tween(2000, easing = LinearEasing))
            delay(700)
        }
        at.snapTo(0f)
        at.animateTo(REST, tween(1300, easing = LinearEasing))
    }
    val turn = animateFloatAsState(lesson.ordinal.toFloat(), spring(.7f, 400f))
    fun seen() = (1 - smooth(0f, .3f, maxOf(motion.menu, motion.look, motion.settings))) * motion.arrived.coerceIn(0f, 1f)
    Canvas(Modifier.fillMaxSize()) {
        val path = when {
            says != said -> return@Canvas
            motion.listOpen -> Sweep(size.width / 2, size.height * .2f, up = size.height * -.26f)
            motion.lettersOpen -> {
                if (stage.overflows(rows)) return@Canvas
                val top = stage.gather(rows, motion.letter)
                Sweep(Offset(size.width / 2, empty(stage.statusBar, top, top + rows * stage.row, size.height - 100 * stage.dp)))
            }
            else -> lesson.path(stage)
        }
        finger(at.value, path.from, path.to, 19 * stage.dp, Color.White, DARK, .45f, seen())
    }
    Box(
        Modifier.fillMaxWidth().padding(horizontal = SIDE.dp).graphicsLayer {
            val t = up.value
            alpha = (t * 1.6f).coerceIn(0f, 1f) * seen()
            val low = min(stage.glass.top - 16 * stage.dp, stage.size.height - stage.navigationBar - 24 * stage.dp)
            // Never on the clock they are to hold.
            val covers = said == Lesson.Clock.says && stage.clock.center.y in low - size.height - 24 * stage.dp..low
            translationY = (if (covers) stage.clock.top - 40 * stage.dp else low) - size.height + (1 - t) * 22 * stage.dp
            scaleX = .9f + .1f * t
            scaleY = scaleX
        },
        Alignment.Center,
    ) {
        Column(
            Modifier.background(DARK, RoundedCornerShape(26.dp)).padding(horizontal = 22.dp, vertical = 14.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally,
        ) {
            BasicText(said, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Body.copy(color = Color.White, textAlign = TextAlign.Center))
            // One for each lesson. The longest is where they are.
            Canvas(Modifier.size((Lesson.entries.size * 11 + 5).dp, 5.dp)) {
                var x = 0f
                for (i in Lesson.entries.indices) {
                    val near = (1 - abs(i - turn.value)).coerceIn(0f, 1f)
                    val wide = (5 + 10 * near) * density
                    drawRoundRect(Color.White, Offset(x, 0f), Size(wide, size.height), CornerRadius(size.height / 2), alpha = lerp(.35f, 1f, near))
                    x += wide + 6 * density
                }
            }
        }
    }
}

private val DARK = Color(0xFF17171B)
