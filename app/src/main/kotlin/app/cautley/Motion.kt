package app.cautley

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.tanh

/** Two numbers drive everything on screen: how far up the list is, and how far out the alphabet is. */
class Motion(private val scope: CoroutineScope) {
    private val list = Animatable(0f)
    private val edge = Animatable(0f)
    private val order = Animatable(0f)
    private val held = Animatable(0f)
    private val bead = Animatable(0f)
    private val wheel = Animatable(0f)
    private val beat = Animatable(0f)
    private val loose = Animatable(0f)
    private val shrunk = Animatable(0f)
    private val under = Animatable(0f)
    private val back = Animatable(1f)
    private val stack = Animatable(0f)
    private val hold = Animatable(0f)
    private val page = Animatable(0f)
    private val looks = Animatable(0f)
    private val tools = Animatable(0f)
    private val job = Animatable(0f)

    val open get() = list.value
    val out get() = edge.value
    /** Height of the drop that carries the chosen letter. */
    val drop get() = bead.value
    val dropSpeed get() = bead.velocity
    /** Which letter faces out of the drop. In between two, both show. */
    val reel get() = wheel.value
    /** Kicked by every new letter, then rings out. */
    val pulse get() = beat.value
    /** 0 while the drop hangs off the rail, 1 once it stands in line with the letters, between two halves of the rail. */
    val free get() = loose.value
    val freeSpeed get() = loose.velocity
    fun lateFree(seconds: Float) = frees.at(seconds)
    /** The search bar gathers into a bubble at 1, and is below the screen when [sunk] is 1. */
    val gathered get() = shrunk.value
    val sunk get() = under.value
    /** 1 while the bar waits at the height the keyboard is about to reach, 0 once it rides the keyboard. */
    val waiting get() = held.value
    /** 0 as an app closes over the home screen, then springs to 1. */
    val arrived get() = back.value
    /** The same a moment later, for whatever stands [steps] away from the app just closed. */
    fun landed(steps: Int) = homes.at(steps * .045f)
    /** How far the dock's upper floor is up, for the widgets. */
    val card get() = stack.value
    val menu get() = hold.value
    val settings get() = page.value
    /** How far the dock's upper floor is up, for changing the clock. */
    val look get() = looks.value
    /** 1 while a widget is being changed. */
    val edit get() = tools.value
    /** How far the list has gone over to the work apps. */
    val worked get() = job.value
    /** When a finger was last on the dock's upper floor. */
    var touched = 0L

    var listOpen by mutableStateOf(false)
        private set
    /** True once the list has been scrolled, until search is wanted again. */
    var tucked by mutableStateOf(false)
        private set
    var atWork by mutableStateOf(false)
        private set
    var side by mutableIntStateOf(1)
    var letter by mutableStateOf<Char?>(null)
        private set
    var cardOpen by mutableStateOf(false)
        private set
    var menuOpen by mutableStateOf(false)
        private set
    var settingsOpen by mutableStateOf(false)
        private set
    var lookOpen by mutableStateOf(false)
        private set

    private val sheet = Trail { list.value }
    private val sides = Trail { edge.value }
    private val homes = Trail { back.value }
    private val frees = Trail { loose.value }

    /** Going up, the top leads. Coming down, the bottom leads. Either way nothing runs into its neighbour. */
    fun rowOpen(row: Float) = sheet.at(lerp(row * .011f, (14 - row).coerceAtLeast(0f) * .01f, order.value))
    fun clockOpen() = sheet.at(order.value * .175f)
    fun lateOut(seconds: Float) = sides.at(seconds)
    val speed get() = (list.value - sheet.at(.03f)) / .03f

    suspend fun follow(): Unit = coroutineScope {
        launch { sheet.follow() }
        launch { sides.follow() }
        launch { homes.follow() }
        launch { frees.follow() }
    }

    /** Where the finger has put the sheet. A quick flick can end before a single frame has drawn it. */
    private var hand = 0f

    suspend fun leave() {
        back.snapTo(0f)
    }

    fun arrive() {
        scope.launch { back.animateTo(1f, spring(.52f, 210f)) }
    }

    /**
     * Pulling the notification panel down pushes the clock and the dock down with it, by [far] of the way.
     * Only a finger here does that: Android does not say what else it may be that lies over the home screen.
     */
    fun sink(far: Float) {
        scope.launch { back.snapTo(1 - SUNK * tanh(far)) }
    }

    fun sink() {
        scope.launch { back.animateTo(1 - SUNK, spring(.8f, 260f)) }
    }

    /** The panel is let go, and they spring back up. */
    fun rise() {
        if (back.targetValue != 1f || back.value != 1f && !back.isRunning) arrive()
    }

    /** Where the finger has it. Several moves can come in one frame, before the first has landed. */
    private var pulled: Float? = null

    fun pullCard(by: Float) {
        val at = ((pulled ?: stack.value) + by).coerceIn(0f, 1.04f)
        pulled = at
        scope.launch { stack.snapTo(at) }
    }

    fun moveCard(open: Boolean, velocity: Float = 0f) {
        if (open && lookOpen) return
        cardOpen = open
        pulled = null
        scope.launch { stack.animateTo(if (open) 1f else 0f, spring(if (open) .7f else .82f, 230f), velocity) }
    }

    fun settleCard(velocity: Float) = moveCard(if (abs(velocity) > .8f) velocity > 0 else (pulled ?: stack.value) > if (cardOpen) .8f else .25f, velocity)

    fun moveMenu(open: Boolean) {
        menuOpen = open
        scope.launch { hold.animateTo(if (open) 1f else 0f, spring(if (open) .68f else 1f, if (open) 420f else 900f)) }
    }

    fun moveEdit(open: Boolean) {
        scope.launch { tools.animateTo(if (open) 1f else 0f, spring(if (open) .5f else .9f, 380f)) }
    }

    fun moveSettings(open: Boolean) {
        settingsOpen = open
        scope.launch { page.animateTo(if (open) 1f else 0f, spring(.86f, 260f)) }
    }

    fun moveLook(open: Boolean) {
        if (open == lookOpen) return
        lookOpen = open
        if (open) moveCard(false)
        scope.launch { looks.animateTo(if (open) 1f else 0f, spring(if (open) .74f else .86f, 230f)) }
    }

    fun dragSettings(to: Float) {
        scope.launch { page.snapTo(to) }
    }

    fun grab() {
        hand = list.value
        if (!listOpen && list.value < .05f) scope.launch { held.snapTo(1f) }
        scope.launch { list.stop() }
    }

    fun drag(by: Float) {
        hand = (hand + by).coerceIn(0f, 1f)
        val at = hand
        scope.launch { list.snapTo(at) }
    }

    /** Whether the sheet would open if the finger let go of it here. */
    val past get() = hand > if (listOpen) .85f else .15f

    fun settle(velocity: Float) = move(
        when {
            velocity > .7f -> true
            velocity < -.7f -> false
            else -> past
        },
        velocity,
    )

    fun move(open: Boolean, velocity: Float = 0f) {
        listOpen = open
        if (open) {
            hideLetters()
        } else {
            release()
            untuck()
            turn(false)
        }
        scope.launch { order.animateTo(if (open) 0f else 1f, spring(1f, 800f)) }
        scope.launch {
            list.animateTo(if (open) 1f else 0f, spring(.76f, if (open) 130f else 110f, .0005f), velocity)
        }
    }

    /** The list is moving: search gets out of the way. */
    fun tuck() {
        if (tucked && under.targetValue == 1f) return
        tucked = true
        scope.launch { shrunk.animateTo(1f, spring(.9f, 420f)) }
        scope.launch { under.animateTo(1f, spring(1f, 260f)) }
    }

    /** The finger has left the list: search waits in a bubble. */
    fun surface() {
        if (tucked) scope.launch { under.animateTo(0f, spring(.58f, 380f)) }
    }

    fun untuck() {
        if (!tucked) return
        tucked = false
        scope.launch { shrunk.animateTo(0f, spring(.7f, 300f)) }
        scope.launch { under.animateTo(0f, spring(.8f, 380f)) }
    }

    /** From one side of the phone to the other. Search waits in its bubble meanwhile. */
    fun goToWork(there: Boolean) {
        turn(there)
        release()
        if (tucked) return
        tucked = true
        scope.launch { shrunk.animateTo(1f, spring(.9f, 420f)) }
    }

    private fun turn(there: Boolean) {
        atWork = there
        scope.launch { job.animateTo(if (there) 1f else 0f, spring(1f, 90f)) }
    }

    fun release() {
        scope.launch { held.animateTo(0f, spring(1f, 300f)) }
    }

    val lettersOpen by derivedStateOf { letter != null }

    fun showLetters(side: Int) {
        this.side = side
        scope.launch { edge.animateTo(1f, spring(.66f, 320f)) }
    }

    fun point(letter: Char, i: Int, y: Float) {
        val arriving = edge.value < .02f
        this.letter = letter
        if (arriving) {
            scope.launch { bead.snapTo(y) }
            scope.launch { wheel.snapTo(i.toFloat()) }
            scope.launch { loose.snapTo(0f) }
            return
        }
        scope.launch { bead.animateTo(y, spring(.55f, 620f)) }
        scope.launch { wheel.animateTo(i.toFloat(), spring(.62f, 480f)) }
        scope.launch { loose.animateTo(0f, spring(.6f, 420f)) }
        kick(26f)
    }

    /** The finger has left the letters: the drop falls into the rail, and splits it. */
    fun letGo() {
        scope.launch { loose.animateTo(1f, spring(.5f, 230f)) }
        kick(-34f)
    }

    private fun kick(speed: Float) {
        scope.launch { beat.animateTo(0f, spring(.32f, 520f), beat.velocity * .4f + speed) }
    }

    fun hideLetters() {
        letter = null
        scope.launch { edge.animateTo(0f, spring(.8f, 260f)) }
    }

    suspend fun shutCard() {
        cardOpen = false
        stack.snapTo(0f)
    }

    suspend fun shutMenu() {
        menuOpen = false
        hold.snapTo(0f)
    }

    suspend fun reset() {
        listOpen = false
        tucked = false
        atWork = false
        job.snapTo(0f)
        letter = null
        list.snapTo(0f)
        shrunk.snapTo(0f)
        under.snapTo(0f)
        edge.snapTo(0f)
        order.snapTo(0f)
        held.snapTo(0f)
        lookOpen = false
        looks.snapTo(0f)
        shutMenu()
    }
}

private const val SUNK = .8f

/** Remembers where a value has just been, so that one thing can follow another a moment later. */
class Trail(private val now: () -> Float) {
    private val times = LongArray(LENGTH)
    private val values = FloatArray(LENGTH)
    private var head = 0
    private var frame by mutableLongStateOf(0)
    private var scale = 1f

    fun at(secondsAgo: Float): Float {
        val latest = now()
        val then = frame - (secondsAgo * scale * 1e9f).toLong()
        if (then >= frame) return latest
        var after = head
        repeat(LENGTH - 1) {
            val before = (after - 1 + LENGTH) % LENGTH
            if (times[before] <= then) {
                val span = (times[after] - times[before]).coerceAtLeast(1)
                return lerp(values[before], values[after], ((then - times[before]).toFloat() / span).coerceIn(0f, 1f))
            }
            after = before
        }
        return values[after]
    }

    suspend fun follow() {
        while (true) {
            scale = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
            val rest = values[head]
            snapshotFlow(now).first { it != rest }
            withFrameNanos { push(it - 1, rest) }
            var moved = 0L
            do {
                val time = withFrameNanos {
                    if (now() != values[head] || moved == 0L) moved = it
                    push(it, now())
                    it
                }
            } while (time - moved < REACH * scale)
            // Whoever asks from now on, however late, sees where things came to rest.
            values.fill(values[head])
            frame++
        }
    }

    private fun push(time: Long, value: Float) {
        head = (head + 1) % LENGTH
        times[head] = time
        values[head] = value
        frame = time
    }

    private companion object {
        const val LENGTH = 96
        const val REACH = 300_000_000L
    }
}

/** Scrolling stretches the rows behind the thumb and squeezes the ones ahead, then they spring level. */
class Stretch {
    var value by mutableFloatStateOf(0f)
        private set
    private var travelled by mutableFloatStateOf(0f)
    private var speed = 0f

    fun moved(rows: Float) {
        travelled += rows
    }

    suspend fun follow() {
        var seen = travelled
        while (true) {
            snapshotFlow { travelled }.first { it != seen }
            var last = withFrameNanos { it }
            do {
                withFrameNanos {
                    val dt = ((it - last) / 1e9f).coerceIn(.001f, .033f)
                    last = it
                    val pull = tanh((travelled - seen) / dt * .035f)
                    seen = travelled
                    speed += ((pull - value) * 260f - speed * 20f) * dt
                    value += speed * dt
                }
            } while (abs(value) > .002f || abs(speed) > .02f)
            value = 0f
            speed = 0f
        }
    }
}

fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

fun smooth(from: Float, to: Float, x: Float): Float {
    val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}
