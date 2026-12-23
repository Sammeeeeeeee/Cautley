package app.cautley

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect as PixelRect
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun Launcher(apps: Apps, now: Long, visits: Int, isHome: Boolean) {
    val view = LocalView.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val palette = palette()

    val ime = WindowInsets.ime
    val imeTarget = WindowInsets.imeAnimationTarget
    val prefs = remember { context.getSharedPreferences("home", Context.MODE_PRIVATE) }
    val motion = remember { Motion(scope) }
    val stage = remember(density) {
        Stage(motion, density) { ime.getBottom(density) }.apply { usualKeyboard = prefs.getInt("keyboard", 0).toFloat() }
    }
    val glass = remember { Glass() }
    val stretch = remember { Stretch() }
    val list = rememberLazyListState()
    val query = rememberTextFieldState()
    val field = remember { FocusRequester() }
    val pressed = remember { List(TOP) { MutableInteractionSource() } }

    val typed = query.text.isNotBlank()
    val found = remember(apps.all, query.text.toString()) { search(apps.all, query.text.toString()) }
    val searching = animateFloatAsState(if (typed) 1f else 0f, spring(.85f, 420f))
    val groups = remember(apps.all) { apps.all.groupBy(App::initial).toSortedMap(compareBy({ it == '#' }, { it })).toMap() }
    val top = rememberTop(apps.top, pressed, stage)

    val statusBar = WindowInsets.statusBars.union(WindowInsets.displayCutout).getTop(density)
    val navigationBar = WindowInsets.navigationBars.getBottom(density)
    SideEffect {
        stage.statusBar = statusBar.toFloat()
        stage.navigationBar = navigationBar.toFloat()
        stage.letters = if (groups.isEmpty()) emptyList() else groups.keys.toList() + SEARCH
    }

    val taps = remember {
        Taps(
            open = { app, from ->
                val options = ActivityOptions.makeClipRevealAnimation(
                    view, from.left.toInt(), from.top.toInt(), from.width.toInt(), from.height.toInt(),
                )
                apps.open(app, from.pixels(), options.toBundle())
            },
            details = { app, from ->
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                apps.details(app, from.pixels())
            },
        )
    }

    LaunchedEffect(motion) { motion.follow() }
    LaunchedEffect(stretch) { stretch.follow() }
    LaunchedEffect(visits) {
        focus.clearFocus()
        query.clearText()
        motion.reset()
        list.scrollToItem(0)
    }
    LaunchedEffect(motion.listOpen, motion.tucked) {
        if (motion.listOpen && !motion.tucked) {
            field.requestFocus()
            keyboard?.show()
            delay(700)
            motion.release()
        } else {
            keyboard?.hide()
            focus.clearFocus()
            if (motion.listOpen) return@LaunchedEffect
            query.clearText()
            snapshotFlow { motion.open }.first { it < .01f }
            list.scrollToItem(0)
        }
    }
    LaunchedEffect(list.isScrollInProgress) {
        if (list.isScrollInProgress) return@LaunchedEffect
        delay(200)
        motion.surface()
    }
    LaunchedEffect(motion.letter) {
        if (motion.letter == null) return@LaunchedEffect
        delay(2000)
        motion.letGo()
        view.performHapticFeedback(POP)
    }
    LaunchedEffect(stage) {
        snapshotFlow { imeTarget.getBottom(density) to ime.getBottom(density) }.collect { (target, height) ->
            if (target <= navigationBar || target != height) return@collect
            stage.usualKeyboard = target.toFloat()
            prefs.edit { putInt("keyboard", target) }
            motion.release()
        }
    }
    PredictiveBackHandler(motion.listOpen || motion.lettersOpen) { progress ->
        try {
            if (motion.listOpen) {
                motion.grab()
                var before = 0f
                progress.collect { motion.drag((before - it.progress) * .15f); before = it.progress }
                motion.move(false)
            } else {
                progress.collect {}
                motion.hideLetters()
            }
        } catch (_: CancellationException) {
            if (motion.listOpen) motion.move(true)
        }
    }

    val pull = remember(stage) { Pull(stage, stretch) { keyboard?.hide() } }
    val letterApps by rememberUpdatedState(groups)

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged {
                stage.size = it.toSize()
                if (stage.usualKeyboard == 0f) stage.usualKeyboard = it.height * .36f
                val side = (EDGE * stage.dp).toInt()
                view.systemGestureExclusionRects =
                    listOf(PixelRect(0, 0, side, it.height), PixelRect(it.width - side, 0, it.width, it.height))
            }
            .pointerInput(stage) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (motion.listOpen) return@awaitEachGesture
                    val reach = (if (motion.lettersOpen) 56 else EDGE) * stage.dp
                    val side = when {
                        down.position.x < reach && (motion.side < 0 || !motion.lettersOpen) -> -1
                        down.position.x > size.width - reach && (motion.side > 0 || !motion.lettersOpen) -> 1
                        else -> 0
                    }
                    if (side != 0 && motion.open < .05f && down.position.y < stage.dockY - 38 * stage.dp) {
                        if (stage.letters.isEmpty()) return@awaitEachGesture
                        fun follow(at: Offset) {
                            val inward = if (side > 0) size.width - at.x else at.x
                            val chosen = motion.letter
                            if (chosen != null && chosen != SEARCH && inward > PICK * stage.dp) {
                                val rows = letterApps[chosen].orEmpty()
                                val row = rows.indices.minByOrNull { abs(stage.gather(rows.size, it) - at.y) } ?: -1
                                if (row != motion.picked) view.performHapticFeedback(TICK)
                                motion.picked = row
                                return
                            }
                            motion.picked = -1
                            val i = stage.letterAt(at.y)
                            if (stage.letters[i] == chosen) return
                            view.performHapticFeedback(TICK)
                            motion.point(stage.letters[i], i, stage.letterY(i))
                        }
                        down.consume()
                        motion.showLetters(side)
                        follow(down.position)
                        drag(down.id) {
                            it.consume()
                            follow(it.position)
                        }
                        currentEvent.changes.find { it.id == down.id }?.let { follow(it.position) }
                        if (motion.letter == SEARCH) {
                            motion.move(true)
                            return@awaitEachGesture
                        }
                        val app = letterApps[motion.letter]?.getOrNull(motion.picked) ?: return@awaitEachGesture
                        val y = stage.gather(letterApps[motion.letter].orEmpty().size, motion.picked)
                        taps.open(app, Rect(Offset(stage.column, y), 14 * stage.dp))
                        return@awaitEachGesture
                    }
                    val tracker = VelocityTracker()
                    tracker.addPointerInputChange(down)
                    var over = 0f
                    val start = awaitVerticalTouchSlopOrCancellation(down.id) { change, slop ->
                        change.consume()
                        over = slop
                    } ?: return@awaitEachGesture
                    motion.hideLetters()
                    if (over > 0 && motion.open < .02f) {
                        var pulled = over
                        var shown = false
                        verticalDrag(start.id) {
                            pulled += it.positionChange().y
                            it.consume()
                            if (pulled > 40 * stage.dp && !shown) {
                                shown = true
                                context.showNotifications()
                            }
                        }
                        return@awaitEachGesture
                    }
                    motion.grab()
                    motion.drag(-over / stage.travel)
                    tracker.addPointerInputChange(start)
                    verticalDrag(start.id) {
                        tracker.addPointerInputChange(it)
                        motion.drag(-it.positionChange().y / stage.travel)
                        it.consume()
                    }
                    motion.settle(-tracker.calculateVelocity().y / stage.travel)
                }
            },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    clip = true
                    if (stage.size.height > 0) renderEffect = glass.over(stage, palette)
                }
                .background(palette.ground),
        ) {
            Clock(now, stage, palette)
            Box(Modifier.fillMaxSize().nestedScroll(pull)) {
                AppList(found, top, pressed, typed, searching::value, list, stretch, stage, palette, taps)
                TopApps(top, false, searching::value, list, stretch, stage, palette)
            }
            // Above the list, which would otherwise take every touch while it is closed.
            if (!motion.listOpen) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = (if (motion.lettersOpen) 56 else EDGE).dp)
                        .combinedClickable(
                            null,
                            indication = null,
                            onLongClickLabel = "Wallpaper",
                            onLongClick = { context.go(Intent(Intent.ACTION_SET_WALLPAPER)) },
                            onClick = motion::hideLetters,
                        )
                        .semantics {
                            customActions = listOf(CustomAccessibilityAction("All apps") { motion.move(true); true })
                        },
                )
                ClockTarget(now, stage)
                Ask(apps, isHome, stage, palette)
            }
            LetterApps(groups[motion.letter].orEmpty(), stage, palette, taps)
            Fade(stage, palette)
        }
        TopApps(top, true, searching::value, list, stretch, stage, palette)
        Letters(stage, palette)
        if (!motion.listOpen) DockTargets(top, pressed, stage, taps)
        Search(query, field, stage, palette) { found.firstOrNull()?.let { taps.open(it, Rect(Offset(stage.column, stage.first), 14 * stage.dp)) } }
        SearchTarget(stage)
    }
}

/** Nothing shows below the bar, and rows go out before the status bar. */
@Composable
private fun Fade(stage: Stage, palette: Palette) = Canvas(Modifier.fillMaxSize()) {
    val open = (stage.motion.open * 6).coerceIn(0f, 1f)
    if (open <= 0) return@Canvas
    val clear = palette.ground.copy(alpha = 0f)
    val bar = stage.glass
    drawRect(Brush.verticalGradient(listOf(clear, palette.ground), bar.center.y, bar.bottom), Offset(0f, bar.center.y), alpha = open)
    val top = stage.statusBar + 20 * stage.dp
    drawRect(
        Brush.verticalGradient(0f to palette.ground, stage.statusBar / top to palette.ground.copy(alpha = .94f), 1f to clear, startY = 0f, endY = top),
        size = size.copy(height = top),
        alpha = smooth(.75f, 1f, stage.motion.open),
    )
}

@Composable
private fun Search(
    query: androidx.compose.foundation.text.input.TextFieldState,
    field: FocusRequester,
    stage: Stage,
    palette: Palette,
    go: () -> Unit,
) {
    val motion = stage.motion
    if (!motion.listOpen && motion.open < .01f) return
    val active = motion.listOpen && !motion.tucked
    val hint = androidx.compose.ui.text.rememberTextMeasurer().let { it.measure("Search", Name.copy(fontSize = Name.fontSize * .84f)) }
    Box(
        Modifier
            .graphicsLayer {
                translationY = stage.glass.center.y - size.height / 2
                // Clipping also keeps touches beside the glass for the rows behind it.
                shape = Span(stage.glass.left, stage.glass.right)
                clip = true
            }
            .fillMaxWidth()
            .height(56.dp)
            .draggable(
                rememberDraggableState { motion.drag(-it / stage.travel) },
                Orientation.Vertical,
                enabled = active,
                onDragStarted = { motion.grab() },
                onDragStopped = { motion.settle(-it / stage.travel) },
            )
            .drawWithContent {
                // As the bar gathers into its bubble, its edge wipes the words away and leaves the icon.
                val bar = stage.glass
                val x = 48 * stage.dp
                clipRect(left = bar.left + 20 * stage.dp * stage.gathered.coerceIn(0f, 1f), right = bar.right - 18 * stage.dp) {
                    this@drawWithContent.drawContent()
                    if (query.text.isEmpty()) clipRect(right = x + hint.size.width * smooth(.32f, .72f, motion.open) * 1.1f) {
                        drawText(hint, palette.text.copy(alpha = .5f), Offset(x + 2 * stage.dp, (size.height - hint.size.height) / 2))
                    }
                }
                val icon = smooth(.55f, 1f, stage.gathered)
                if (icon > 0) magnifier(bar.right - bar.height / 2, size.height / 2, 28 * stage.dp * icon, palette.text)
            },
        contentAlignment = androidx.compose.ui.Alignment.CenterStart,
    ) {
        BasicTextField(
            query,
            Modifier.fillMaxWidth().padding(horizontal = 48.dp).focusRequester(field).semantics { contentDescription = "Search apps" },
            enabled = active,
            textStyle = Name.copy(color = palette.text, fontSize = Name.fontSize * .84f),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go),
            onKeyboardAction = { go() },
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(palette.ink),
        )
    }
}

private data class Span(val left: Float, val right: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
        Outline.Rectangle(Rect(left, 0f, right, size.height))
}

/** Search, waiting in its bubble. */
@Composable
private fun SearchTarget(stage: Stage) {
    if (!stage.motion.listOpen || !stage.motion.tucked) return
    Box(
        Modifier
            .offset { stage.glass.center.let { IntOffset((it.x - 32 * stage.dp).roundToInt(), (it.y - 32 * stage.dp).roundToInt()) } }
            .size(64.dp)
            .semantics { contentDescription = "Search" }
            .clickable(null, null, onClick = stage.motion::untuck),
    )
}

@Composable
private fun ClockTarget(now: Long, stage: Stage) {
    val context = LocalContext.current
    val motion = stage.motion
    if (stage.size.height == 0f || motion.lettersOpen) return
    val edge = EDGE * stage.dp
    val at = stage.clock.run { copy(left = maxOf(left, edge), right = minOf(right, stage.size.width - edge)) }
    Box(
        Modifier
            .offset { IntOffset(at.left.roundToInt(), at.top.roundToInt()) }
            .size(Dp(at.width / stage.dp), Dp(at.height / stage.dp))
            .semantics { contentDescription = android.text.format.DateFormat.getTimeFormat(context).format(now) }
            .clickable(null, null) { context.go(Intent(AlarmClock.ACTION_SHOW_ALARMS)) },
    )
}

/** The two things only the person can allow, one at a time, and gone once they have. */
@Composable
private fun Ask(apps: Apps, isHome: Boolean, stage: Stage, palette: Palette) {
    val context = LocalContext.current
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    val text = when {
        !isHome -> "Set as home app"
        !apps.usageAllowed -> "Show my most used apps"
        else -> return
    }
    if (stage.motion.lettersOpen) return
    BasicText(
        text,
        Modifier
            .graphicsLayer { translationY = stage.statusBar + 28 * stage.dp - stage.motion.open * stage.travel }
            .clickable(null, null) {
                if (!isHome) role.launch(context.getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_HOME))
                else if (!context.go(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, "package:${context.packageName}".toUri())))
                    context.go(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
            .padding(horizontal = 32.dp, vertical = 14.dp),
        Name.copy(color = palette.text),
    )
}

/** Dragging down past the top of the list brings the sheet down with the finger. */
private class Pull(private val stage: Stage, private val stretch: Stretch, private val hideKeyboard: () -> Unit) : NestedScrollConnection {
    private val motion = stage.motion
    private var pulling = false

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        if (pulling) {
            motion.drag(-available.y / stage.travel)
            if (motion.open >= 1f && available.y < 0) pulling = false
            return available
        }
        if (available.y < -1) hideKeyboard()
        return Offset.Zero
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        stretch.moved(consumed.y / stage.row)
        if (source == NestedScrollSource.UserInput && abs(consumed.y) > 1) motion.tuck()
        if (source != NestedScrollSource.UserInput || available.y <= 0 || !motion.listOpen) return Offset.Zero
        pulling = true
        motion.grab()
        motion.drag(-available.y / stage.travel)
        return available
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!pulling) return Velocity.Zero
        pulling = false
        motion.settle(-available.y / stage.travel)
        return available
    }
}

private const val EDGE = 28
private const val PICK = 110
private val TICK = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK
private val POP = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.CONFIRM

private fun Rect.pixels() = PixelRect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())

/** A launcher that crashes stops being the home app, so nothing that fails to open may bring it down. */
private fun Context.go(intent: Intent) = runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

/** There is no public call for this; every launcher does it this way. */
@SuppressLint("WrongConstant", "PrivateApi")
private fun Context.showNotifications() {
    val _ = runCatching { Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(getSystemService("statusbar")) }
}
