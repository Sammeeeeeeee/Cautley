package app.cautley

import android.content.Context
import android.content.pm.LauncherApps
import android.content.res.Resources
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The part of the phone that an employer looks after. */
class Employer(context: Context) {
    private val users = context.getSystemService(UserManager::class.java)
    private val launcher = context.getSystemService(LauncherApps::class.java)
    private val packages = context.packageManager

    fun has(user: UserHandle) = user != Process.myUserHandle() && runCatching {
        // To Android, Samsung's Secure Folder was one more employer before One UI 8.
        if (Build.MANUFACTURER == "samsung" && user.hashCode() == SECURE) return@runCatching false
        if (Build.VERSION.SDK_INT >= 35) return@runCatching launcher.getLauncherUserInfo(user)?.userType == UserManager.USER_TYPE_PROFILE_MANAGED
        // Before that, Android only tells by what it calls the apps: "Work Mail", or "2nd Work Mail" where a Secure Folder came first.
        val label = "${packages.getUserBadgedLabel("", user)}"
        val system = Resources.getSystem()
        listOf("", "_2", "_3").map { system.getIdentifier("managed_profile_label_badge$it", "string", "android") }.any { it != 0 && system.getString(it, "") == label }
    }.getOrDefault(false)

    fun isPaused(user: UserHandle) = user != Process.myUserHandle() && runCatching { users.isQuietModeEnabled(user) }.getOrDefault(false)

    /** Only the home app may. Android asks for the work PIN first, if there is one. */
    fun pause(user: UserHandle, on: Boolean) = runCatching { users.requestQuietModeEnabled(on, user) }
}

private const val SECURE = 150

/** An app as search finds it. If it is on both sides of the phone, the other [copy] is in the same row. */
data class Found(val app: App, val copy: App? = null)

fun List<App>.paired(): List<Found> {
    val both = groupBy { it.info.componentName }.filterValues { some -> some.size == 2 && some.count(App::work) == 1 }
    return mapNotNull { app ->
        val pair = both[app.info.componentName] ?: return@mapNotNull Found(app)
        if (pair[0] === app) Found(app, pair[1]) else null
    }
}

/** How far the row at [y] has gone over to work. That begins at the button, and goes up the list. */
fun Stage.turned(y: Float) = (worked * (1 + WAVE) - WAVE * (1 - y / size.height.coerceAtLeast(1f))).coerceIn(0f, 1f)

private const val WAVE = .8f

/** The work apps. Each opens out of the icon that was in its place. */
@Composable
fun WorkList(
    apps: Apps, here: Boolean, mayPause: Boolean, searching: () -> Float,
    list: LazyListState, stretch: Stretch, stage: Stage, palette: Palette, taps: Taps,
) {
    val feel = LocalFeel.current
    LazyColumn(
        Modifier.fillMaxSize().then(if (here) Modifier else Modifier.clearAndSetSemantics {}),
        state = list,
        contentPadding = remember(stage) { stage.room() },
        userScrollEnabled = here,
        overscrollEffect = null,
    ) {
        fun come(key: Any) = stage.turned(list.top(key) + stage.row / 2) * (1 - searching())
        fun told(i: Int) = if (i < TOP) told(stage.topOpen(i)) else 1f
        /** On the way home the first four go to the dock, each with the icon it turns back into. */
        fun Modifier.along(i: Int, key: Any) = graphicsLayer {
            val y = list.top(key)
            if (i >= TOP) return@graphicsLayer run { translationY = stage.rowShift(y, stretch) }
            val open = stage.topOpen(i)
            val seat = stage.seat(i)
            val rest = y + stage.row / 2
            translationX = stage.across(seat.x, open) - stage.column
            translationY = lerp(seat.y, rest + stage.stretched((rest - stage.first) / stage.row, stretch), open) - rest
        }
        itemsIndexed(apps.work, key = { _, app -> app.id }) { i, app ->
            AppRow(
                app, palette, palette.text, Modifier.along(i, app.id),
                stage, taps, enabled = here, come = { come(app.id) }, told = { told(i) },
            )
        }
        if (mayPause) item(PAUSE) {
            Row(
                Modifier
                    .along(apps.work.size, PAUSE)
                    .graphicsLayer { alpha = smooth(.3f, 1f, come(PAUSE)) * told(apps.work.size) }
                    .fillMaxWidth()
                    .height(Dp(stage.row / stage.dp))
                    .clickable(null, null, here, role = Role.Button) {
                        feel.press()
                        apps.pauseWork(!apps.workPaused)
                    }
                    .padding(horizontal = MARGIN.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(ICON.dp)) {
                    val r = size.width * .17f
                    val line = Stroke(size.width * .085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    if (!apps.workPaused) for (x in listOf(-r * .7f, r * .7f)) drawLine(palette.work.plate, center + Offset(x, -r), center + Offset(x, r), line.width, StrokeCap.Round)
                    else drawPath(Path().apply {
                        moveTo(center.x - r * .7f, center.y - r)
                        lineTo(center.x + r, center.y)
                        lineTo(center.x - r * .7f, center.y + r)
                        close()
                    }, palette.work.plate, style = line)
                }
                BasicText(if (apps.workPaused) "Resume work" else "Pause work", Modifier.padding(start = GAP.dp), Body.copy(color = palette.work.plate))
            }
        }
    }
}

private const val PAUSE = "pause"

/** At work, the wallpaper's other colour comes up from the button. */
@Composable
fun Glow(stage: Stage, palette: Palette, paused: Boolean, searching: () -> Float) {
    val awake by animateFloatAsState(if (paused) .4f else 1f, spring(1f, 300f))
    Canvas(Modifier.fillMaxSize()) {
        val t = stage.worked * (1 - searching())
        if (t < .001f) return@Canvas
        val dp = stage.dp
        val far = hypot(size.width, size.height)
        val front = t * (far + SOFT * dp)
        val strong = awake * if (palette.dark) 1f else .6f
        val stops = Array(33) { i ->
            val away = i / 32f * far
            val near = away / (220 * dp)
            i / 32f to palette.work.ink.copy(alpha = (.05f + .37f / (1 + near * near)) * strong * (1 - smooth(front - SOFT * dp, front, away)))
        }
        drawRect(Brush.radialGradient(*stops, center = Offset(size.width - 64 * dp, stage.barY), radius = far))
    }
}

private const val SOFT = 160

/** The way to work at the end of the search bar, and back again. It says where it leads. */
@Composable
fun Door(stage: Stage, palette: Palette, shown: Boolean, news: Boolean) {
    val motion = stage.motion
    val feel = LocalFeel.current
    val measurer = rememberTextMeasurer()
    val style = Label.copy(fontWeight = FontWeight.SemiBold)
    val work = remember(measurer) { measurer.measure("Work", style) }
    val own = remember(measurer) { measurer.measure("Personal", style) }
    val here = animateFloatAsState(if (shown) 1f else 0f, spring(.85f, 420f))
    val dot = animateFloatAsState(if (news && !motion.atWork) 1f else 0f, spring(.6f, 420f))
    fun back() = smooth(0f, .5f, stage.worked)
    fun wide() = lerp(work.size.width.toFloat(), own.size.width.toFloat(), back()) + 32 * stage.dp
    DisposableEffect(stage) { onDispose { stage.door = { 0f } } }
    SideEffect { stage.door = { here.value.coerceAtLeast(0f) * (wide() + 6 * stage.dp) } }
    if (!motion.listOpen && motion.open < .01f || !shown && here.value < .01f) return
    Spacer(
        Modifier
            .offset { stage.bar.run { IntOffset((right - 8 * stage.dp - wide()).roundToInt(), (center.y - 28 * stage.dp).roundToInt()) } }
            .layout { it, _ ->
                val size = IntOffset(wide().roundToInt(), (56 * stage.dp).roundToInt())
                it.measure(Constraints.fixed(size.x, size.y)).run { layout(width, height) { place(0, 0) } }
            }
            .graphicsLayer {
                alpha = smooth(.55f, .9f, motion.open) * here.value.coerceIn(0f, 1f)
                scaleX = lerp(.8f, 1f, here.value)
                scaleY = scaleX
            }
            .semantics {
                contentDescription = if (motion.atWork) "Show personal apps" else "Show work apps"
                if (news && !motion.atWork) stateDescription = "New notifications"
            }
            .clickable(null, null, shown && motion.listOpen, role = Role.Button) {
                feel.press()
                motion.goToWork(!motion.atWork)
            }
            .drawBehind {
                val t = back()
                val pill = Size(size.width, 40 * stage.dp)
                drawRoundRect(lerp(palette.work.plate, palette.ink, t).copy(alpha = .2f), Offset(0f, center.y - pill.height / 2), pill, CornerRadius(pill.height / 2))
                fun word(it: androidx.compose.ui.text.TextLayoutResult, colour: androidx.compose.ui.graphics.Color, alpha: Float) {
                    if (alpha > 0) drawText(it, colour, center - Offset(it.size.width / 2f, it.size.height / 2f), alpha)
                }
                word(work, palette.work.plate, 1 - smooth(0f, .5f, t))
                word(own, palette.text, smooth(.5f, 1f, t))
                if (dot.value > .01f) drawCircle(palette.work.ink, 4.5f * stage.dp * dot.value, Offset(size.width - 6 * stage.dp, center.y - 17 * stage.dp))
            },
    )
}
