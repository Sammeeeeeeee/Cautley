package app.cautley

import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect as PixelRect
import android.os.Build
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun Launcher(apps: Apps, choices: Choices, pictures: Pictures, music: Music, widgets: Widgets, visit: Visit) {
    val view = LocalView.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    /** While a wallpaper is being changed: whether it is the one for dark mode. */
    val hung = remember { mutableStateOf<Boolean?>(null) }
    var hanging by hung
    val system = isSystemInDarkTheme()
    val night = hanging?.takeIf { it || pictures.night != null } ?: system
    val picture = pictures.of(night)

    val ime = WindowInsets.ime
    val imeTarget = WindowInsets.imeAnimationTarget
    val prefs = remember { context.getSharedPreferences("home", Context.MODE_PRIVATE) }
    val motion = remember { Motion(scope) }
    val stage = remember(density) {
        Stage(motion, density) { ime.getBottom(density) }.apply { usualKeyboard = prefs.getInt("keyboard", 0).toFloat() }
    }
    val depth = depth(choices, picture, stage)
    val light = light({ visit.now }, choices, picture?.sharp != null && !choices.bare(picture))
    val dusk by remember(light) { derivedStateOf { light.value.dusk } }
    val colours = colours(picture, choices, dusk)
    val palette = colours.home
    val page = colours.list
    val bare = animateFloatAsState(if (choices.bare(picture)) 1f else 0f, spring(1f, 500f))
    // Unlike references to them, these are the same every time, and what they are given to need not be composed again.
    val bareness = { bare.value }
    val lamp = { light.value }
    val clockPalette = turning(if (choices.face == Face.Corner) colours.high else palette)
    val behind = rememberGraphicsLayer()
    val home = rememberGraphicsLayer()
    val stretch = remember { Stretch() }
    val list = rememberLazyListState()
    val workList = rememberLazyListState()
    val query = rememberTextFieldState()
    val field = remember { FocusRequester() }
    val pressed = remember { List(TOP) { MutableInteractionSource() } }

    val typed = query.text.isNotBlank()
    // How often each is opened only matters to the search, and changes with every app.
    val found = remember(apps.used, if (typed) apps.opened else null, apps.dock, apps.next, query.text.toString()) {
        if (query.text.isBlank()) ((apps.next + apps.used).distinct() - apps.dock.toSet()).map { Found(it) } else search(apps.opened, query.text.toString()).paired()
    }
    val copies by rememberUpdatedState(found.mapNotNull { it.copy?.id })
    val sure = !typed || found.isNotEmpty() && isSure(found[0].app, query.text.toString())
    val atWork = motion.atWork && !typed
    val working by remember { derivedStateOf { motion.atWork || motion.worked > .001f } }
    val news by remember { derivedStateOf { choices.counts && apps.work.any { it.waiting > 0 } } }
    val searching = animateFloatAsState(if (typed) 1f else 0f, spring(.85f, 420f))
    val sought = { searching.value }
    val elsewhere = rememberElsewhere(apps).chosen(choices)
    val groups = remember(apps.all) {
        apps.all.groupBy(App::initial).toSortedMap(compareBy({ it == '#' }, { it })) + listOf(NEW to apps.fresh).filter { it.second.isNotEmpty() }
    }
    Locks(apps, choices)
    // Something locked can be in the dock, beside a letter, or in the list as far as it is scrolled.
    val secret by remember(groups) {
        derivedStateOf {
            val away = apps.away
            val docked = apps.dock.any { it.id in away }
            when {
                away.isEmpty() || motion.settingsOpen -> false
                motion.open > .05f -> copies.any(away::contains) || list.layoutInfo.visibleItemsInfo.any { if (it.key == "top") docked && query.text.isBlank() else it.key in away }
                else -> docked || groups[motion.letter].orEmpty().any { it.id in away }
            }
        }
    }
    Blinds(choices.blinds && secret)
    val feel = LocalFeel.current
    val lift = remember { Lift(scope) }
    val carry = remember(stage) { Carry(scope, stage, apps, lift, feel) }
    var held by remember { mutableStateOf<Held?>(null) }
    val grip = remember(stage) { Grip(stage, lift, feel) }
    var chosen by remember { mutableStateOf(Page()) }
    val away by remember { derivedStateOf { !chosen.sheet && motion.settings >= .001f } }
    var opening by remember { mutableStateOf<Opening?>(null) }
    val grown = remember { Animatable(0f) }
    val ids = choices.widgets.keys.toList()
    val pager = rememberPagerState { choices.widgets.size + 2 }
    val extras = music.extras
    val much = animateFloatAsState(if (extras.isEmpty()) 0f else 1f, spring(.8f, 380f))
    SideEffect {
        stage.upper = {
            val from = widgets.floor(pager.currentPage, ids, motion.edit, much.value)
            val away = pager.currentPageOffsetFraction
            val to = widgets.floor(pager.currentPage + if (away < 0) -1 else 1, ids, motion.edit, much.value)
            lerp(from, to, abs(away)) * stage.dp
        }
    }
    /** Closed by hand while the music played: it stays closed until something new starts. */
    var dismissed by remember { mutableStateOf(false) }

    var lesson by rememberSaveable { mutableStateOf<Lesson?>(null) }
    var touched by remember { mutableStateOf(false) }
    fun teach(what: Lesson?) {
        lesson = what
        if (what == null) choices.guided = true
    }
    LaunchedEffect(visit.isHome, choices.asked) { if (visit.isHome && choices.asked && lesson == null && !choices.guided && context.canSwipe()) teach(Lesson.Search) }

    val statusBar = WindowInsets.statusBars.union(WindowInsets.displayCutout).getTop(density)
    val navigationBar = WindowInsets.navigationBars.getBottom(density)
    val asks = !visit.isHome || !apps.usageAllowed || lesson != null
    SideEffect {
        stage.statusBar = statusBar.toFloat()
        stage.navigationBar = navigationBar.toFloat()
        stage.asking = if (asks) 42 * stage.dp else 0f
        stage.letters = if (groups.isEmpty()) emptyList() else groups.keys.toList() + SEARCH
    }

    val taps = remember {
        fun open(app: App, art: Art?, from: Rect) {
            if (!apps.open(app, from.pixels(), view.opening(from))) return
            visit.gone = true
            // Android only asks whether to bring it back, or says why it is paused.
            if (app.archived || app.paused) return
            opening = Opening(art, from)
            scope.launch {
                grown.snapTo(0f)
                grown.animateTo(1f, spring(1f, 190f, .001f))
            }
        }
        Taps(
            open = { app, from -> open(app, if (motion.listOpen || motion.lettersOpen || app.home == null) app.list else app.home, from) },
            hold = { app, from ->
                feel.lift()
                lift.pop(app.id)
                keyboard?.hide()
                scope.launch {
                    val offers = apps.shortcuts(app)
                    val archivable = apps.mayArchive(app)
                    val locked = apps.locked(app)
                    // By now it may be on its way along the dock instead.
                    if (carry.app != null) return@launch
                    held = Held(app, offers, archivable, locked)
                    stage.pilled = false
                    stage.held = from
                    motion.moveMenu(true)
                }
            },
            let = { motion.moveMenu(false) },
            lift = lift,
            counting = { choices.counts },
        )
    }
    val top = rememberTop(apps.dock, pressed, taps, stage)

    val forecast = remember { context.cautley.forecast }
    val air = visit.air
    Moving(air, visit, choices, forecast, stage)
    Tilting(stage.tilt, visit, choices, picture, stage)

    /** The last thing said. */
    var told by remember { mutableStateOf<Note?>(null) }
    fun tell(what: String) {
        feel.turn(false)
        told = Note(what)
    }
    val change = change(picture)
    val out = shown(depth.out)
    val unfolded = animateFloatAsState(if (stage.more) 1f else 0f, spring(.8f, 380f))
    SideEffect { stage.unfolded = unfolded::value }
    val may = motion.lookOpen || !Thrift.on
    val deep = choices.behind || choices.tilt || choices.sun || motion.lookOpen
    Each({ listOf(picture, deep, may, motion.lookOpen, visit.arrivals) }) {
        if (deep) pictures.seek(night, may, motion.lookOpen)
    }
    val files = rememberLookFiles(::tell)
    val fitting = rememberFitting(hung, pictures, choices, visit, stage, ::tell)
    LaunchedEffect(motion) { motion.follow() }
    LaunchedEffect(stretch) { stretch.follow() }
    /** The bare home screen, with nobody there yet. */
    suspend fun clear() {
        visit.kept = false
        focus.clearFocus()
        query.clearText()
        motion.reset()
        motion.leave()
        // Scrolling there would wait for a list that may never have been seen.
        list.requestScrollToItem(0)
        workList.requestScrollToItem(0)
    }
    /** The last time it went out of view that everything has been put away for. */
    var cleared by remember { mutableIntStateOf(-1) }
    Each({ visit.leavings }) {
        opening = null
        grown.snapTo(0f)
        motion.shutMenu()
        widgets.edit(null)
        if (!music.playing) motion.shutCard()
        if (!visit.kept) clear()
        cleared = visit.leavings
    }
    LaunchedEffect(motion.menuOpen) { if (!motion.menuOpen && carry.app == null) lift.let() }
    LaunchedEffect(widgets.editing) { motion.moveEdit(widgets.editing != null) }
    LaunchedEffect(motion.cardOpen, motion.listOpen, motion.lettersOpen) { if (!motion.cardOpen || motion.listOpen || motion.lettersOpen) widgets.edit(null) }
    LaunchedEffect(motion.settingsOpen) {
        if (motion.settingsOpen) return@LaunchedEffect
        focus.clearFocus()
        snapshotFlow { motion.settings }.first { it < .01f }
        chosen = Page()
        Widgets.asked = null
    }
    LaunchedEffect(Widgets.asked) {
        if (Widgets.asked == null) return@LaunchedEffect
        chosen = Page(widgets = true)
        motion.moveSettings(true)
    }
    Each({ visit.arrivals to night }) { pictures.look(night) }
    LaunchedEffect(pictures.muzei, night) { if (pictures.muzei) Muzei.turns(context).collect { pictures.look(night) } }
    LaunchedEffect(choices.live) { Notices.again() }
    val lives by remember { derivedStateOf { apps.lives } }
    // By the time anybody swipes up, they are there.
    Each({ listOf(visit.arrivals, choices.errands, apps.all, apps.sure, Notices.calls, Notices.code) }) { apps.plan() }
    LaunchedEffect(choices.suggests, choices.errands) { Night.plan(context) }
    fun start(it: Errand, from: Rect) {
        if (apps.open(it, from.pixels(), view.opening(from))) visit.gone = true
    }
    val hits = rememberCatch(apps, choices.smart, visit, query.text, if (sure) found.size else 0, ::start)
    Each({ visit.covered }) { if (!visit.covered) motion.rise() }
    LaunchedEffect(stage) {
        // Android's back swipe starts at the same edges as the alphabet, so it gets them whenever there is something to go back from.
        snapshotFlow { Triple(stage.size, motion.listOpen || motion.settingsOpen || motion.menuOpen || motion.lookOpen, if (motion.lettersOpen) motion.side else 0) }.collect { (size, page, side) ->
            val edge = (EDGE * stage.dp).toInt()
            val (wide, tall) = size.width.toInt() to size.height.toInt()
            view.systemGestureExclusionRects = if (page) emptyList() else listOfNotNull(
                PixelRect(0, 0, edge, tall).takeIf { side <= 0 },
                PixelRect(wide - edge, 0, wide, tall).takeIf { side >= 0 },
            )
        }
    }
    Each({ visit.arrivals }) {
        stage.source = top.indexOfFirst { it.app === apps.latest }.coerceAtLeast(0)
        // Out of view nothing happens, so leaving may only be dealt with now. It must not undo this.
        snapshotFlow { cleared == visit.leavings }.first { it }
        motion.arrive()
        // Back in search, there is more to type.
        if (!visit.kept || !motion.listOpen || motion.tucked) return@Each
        snapshotFlow { visit.covered }.first { !it }
        if (!visit.kept || !motion.listOpen) return@Each
        field.requestFocus()
        keyboard?.show()
    }
    Each({ visit.forgets }) {
        if (visit.forgets == 0) return@Each
        clear()
        motion.arrive()
    }
    Each({ visit.calls }) {
        if (visit.calls == 0 || visit.isHome && !choices.asked) return@Each
        // Coming home from an app must not show the list it was opened from on the way.
        if (visit.kept && abs(visit.called - visit.since) < 400) {
            clear()
            return@Each motion.arrive()
        }
        visit.kept = false
        // The home gesture first puts away whatever is open. With nothing left to put away, it brings up search.
        val busy = motion.menuOpen || motion.lettersOpen || motion.settingsOpen || motion.lookOpen || motion.listOpen
        motion.moveLook(false)
        motion.moveMenu(false)
        motion.hideLetters()
        motion.moveSettings(false)
        if (motion.listOpen) motion.move(false) else if (!busy && visit.already) motion.move(true)
    }
    // An app that never came: the icon goes back to its place.
    Each({ opening }) {
        if (opening == null) return@Each
        delay(900)
        lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        grown.animateTo(0f, spring(1f, 300f, .001f))
        opening = null
    }
    LaunchedEffect(music.playing, choices.music) {
        if (!choices.music) return@LaunchedEffect
        if (music.playing) {
            if (dismissed || motion.cardOpen) return@LaunchedEffect
            pager.requestScrollToPage(0)
            motion.moveCard(true)
        } else {
            delay(6000)
            dismissed = false
        }
    }
    // Left alone, the panel goes away by itself, but not while it plays or is being changed.
    val idle = { motion.cardOpen && !music.playing && widgets.editing == null && !visit.covered && !motion.settingsOpen }
    Each(idle) {
        if (!idle()) return@Each
        motion.touched = SystemClock.uptimeMillis()
        while (true) delay((motion.touched + IDLE - SystemClock.uptimeMillis()).takeIf { it > 0 } ?: break)
        motion.moveCard(false)
    }
    // A widget that only passes by does not count as seen.
    LaunchedEffect(pager) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow {
                val all = choices.widgets.keys.toList()
                all to if (motion.cardOpen && !motion.listOpen && !motion.settingsOpen) all.getOrNull(pager.settledPage - 1) else null
            }.collectLatest { (_, seen) ->
                if (seen != null) delay(GLANCE)
                widgets.seen(seen)
            }
        }
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }.drop(1).collect { if (motion.cardOpen && pager.isScrollInProgress) feel.step() }
    }
    LaunchedEffect(music.plugged) {
        if (music.plugged == 0 || !choices.music || !music.headphones) return@LaunchedEffect
        dismissed = false
        pager.requestScrollToPage(0)
        motion.moveCard(true)
    }
    // A new widget is shown at once, in its place.
    LaunchedEffect(widgets.added) {
        if (widgets.added == 0) return@LaunchedEffect
        motion.moveSettings(false)
        pager.requestScrollToPage(choices.widgets.size)
        motion.moveCard(true)
    }
    LaunchedEffect(music.headphones) {
        if (!music.headphones && !music.playing && motion.cardOpen && pager.currentPage == 0) motion.moveCard(false)
    }
    var asking by remember { mutableStateOf(false) }
    val paged = motion.listOpen || motion.lettersOpen || motion.settingsOpen || asking
    val behindBars = (if (motion.settingsOpen || asking) colours.page else page).dark
    val above = if (paged) behindBars else colours.high.dark
    val below = if (paged) behindBars else palette.dark
    // Android sets them again whenever the phone turns, or goes dark or light.
    LaunchedEffect(above, below, LocalConfiguration.current) {
        val window = (view.context as android.app.Activity).window
        androidx.core.view.WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = !above
            isAppearanceLightNavigationBars = !below
        }
    }
    SideEffect {
        visit.deep = { motion.listOpen || motion.lettersOpen || motion.lookOpen || motion.settingsOpen }
        visit.where = { app, user ->
            val i = apps.dock.indexOfFirst { it.info.user == user && (it.info.componentName == app || it.packageName == app.packageName) }
            if (i < 0) null else Rect(Offset(stage.slot(i), stage.dockY), DOCKED / 2 * stage.dp)
        }
    }
    Each({ motion.listOpen to motion.tucked }) {
        if (motion.listOpen && !motion.tucked) {
            field.requestFocus()
            keyboard?.show()
            delay(700)
            motion.release()
        } else {
            keyboard?.hide()
            focus.clearFocus()
            if (motion.listOpen) return@Each
            query.clearText()
            snapshotFlow { motion.open }.first { it < .01f }
            list.scrollToItem(0)
            workList.scrollToItem(0)
        }
    }
    val scrolls = { list.isScrollInProgress || workList.isScrollInProgress }
    Each(scrolls) { if (!scrolls()) motion.surface() }
    LaunchedEffect(apps.work.isEmpty()) { if (apps.work.isEmpty() && motion.atWork) motion.goToWork(false) }
    LaunchedEffect(stage) {
        snapshotFlow { imeTarget.getBottom(density) to ime.getBottom(density) }.collect { (target, height) ->
            if (target <= navigationBar || target != height) return@collect
            stage.usualKeyboard = target.toFloat()
            prefs.edit { putInt("keyboard", target) }
            motion.release()
        }
    }
    // Without this, Android would close the home screen and build it again.
    BackHandler {
        if (widgets.editing != null) return@BackHandler widgets.edit(null)
        if (!motion.cardOpen) return@BackHandler
        dismissed = music.playing
        motion.moveCard(false)
    }
    PredictiveBackHandler(motion.lettersOpen || motion.menuOpen || motion.settingsOpen || motion.lookOpen) { progress ->
        try {
            if (motion.menuOpen) {
                progress.collect {}
                return@PredictiveBackHandler motion.moveMenu(false)
            }
            if (motion.settingsOpen) {
                progress.collect { motion.dragSettings(1 - it.progress * .12f) }
                return@PredictiveBackHandler motion.moveSettings(false)
            }
            if (motion.lookOpen) {
                progress.collect {}
                return@PredictiveBackHandler motion.moveLook(false)
            }
            progress.collect {}
            motion.hideLetters()
        } catch (_: CancellationException) {
            if (motion.settingsOpen) motion.moveSettings(true)
        }
    }

    // The keyboard would take the first swipe back for itself. Over it, one is enough to leave the list.
    val leaving = motion.listOpen && !motion.menuOpen && !motion.settingsOpen
    DisposableEffect(leaving) {
        val dispatcher = view.findOnBackInvokedDispatcher()
        if (!leaving || dispatcher == null) return@DisposableEffect onDispose {}
        val back = if (Build.VERSION.SDK_INT < 34) OnBackInvokedCallback { motion.move(false) } else object : OnBackAnimationCallback {
            private var before = 0f
            override fun onBackStarted(event: BackEvent) {
                before = 0f
                motion.grab()
            }
            override fun onBackProgressed(event: BackEvent) {
                motion.drag((before - event.progress) * .15f)
                before = event.progress
            }
            override fun onBackInvoked() = motion.move(false)
            override fun onBackCancelled() = motion.move(true)
        }
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, back)
        onDispose { dispatcher.unregisterOnBackInvokedCallback(back) }
    }

    val corner = remember(view) {
        view.rootWindowInsets?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f
    }
    val pull = remember(stage) { Pull(stage, stretch) { keyboard?.hide() } }
    val lock = {
        feel.press()
        Lock.now()
        Unit
    }

    /** Only asked for while something moves. At rest the screen may slow down as it likes. */
    val fastest = remember(LocalConfiguration.current) { view.display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 0f }
    val seen by animateFloatAsState(if (pictures.ready) 1f else 0f, spring(1f, 600f))
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = seen }
            .preferredFrameRate(if (Thrift.on) fastest.coerceAtMost(60f) else fastest)
            .onSizeChanged {
                stage.size = it.toSize()
                if (stage.usualKeyboard == 0f) stage.usualKeyboard = it.height * .36f
            }
            .then(if (lesson == null) Modifier else Modifier.pointerInput(Unit) {
                awaitPointerEventScope { while (true) touched = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } }
            })
            .pointerInput(stage) {
                awaitEachGesture {
                    // The edge asks first. Otherwise a finger resting there becomes a long press, and the letters stop following it.
                    val down = awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
                    stage.turns.stop()
                    if (motion.listOpen || motion.menuOpen || motion.settingsOpen || motion.lookOpen) {
                        // A sideways swipe is Android's way back, never a tap on what it passes.
                        awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                        return@awaitEachGesture
                    }
                    val side = if (down.position.x > size.width / 2) 1 else -1
                    val inward = if (side > 0) size.width - down.position.x else down.position.x
                    val onDock = !motion.lettersOpen && down.position.y > stage.glass.top
                    val beside = motion.open < .05f && !onDock && stage.letters.isNotEmpty()
                    val rail = if (motion.lettersOpen && motion.side == side) 64 else EDGE
                    if (beside && inward < rail * stage.dp && (!motion.lettersOpen || motion.side == side)) {
                        down.consume()
                        return@awaitEachGesture letters(down.id, down.position, side, stage, feel)
                    }
                    awaitFirstDown(requireUnconsumed = false)
                    val tracker = VelocityTracker()
                    tracker.addPointerInputChange(down)
                    var past = Offset.Zero
                    val start = awaitTouchSlopOrCancellation(down.id) { change, slop ->
                        change.consume()
                        past = slop
                    } ?: return@awaitEachGesture
                    if (abs(past.x) > abs(past.y)) {
                        if (!onDock || past.x < 0 == motion.cardOpen) return@awaitEachGesture
                        val whole = stage.dockWide * .6f
                        val before = motion.cardOpen
                        motion.pullCard(-past.x / whole)
                        horizontalDrag(start.id) {
                            tracker.addPointerInputChange(it)
                            motion.pullCard(-it.positionChange().x / whole)
                            it.consume()
                        }
                        motion.settleCard(-tracker.calculateVelocity().x / whole)
                        if (motion.cardOpen != before) feel.land()
                        dismissed = !motion.cardOpen && music.playing
                        return@awaitEachGesture
                    }
                    val over = past.y
                    if (beside && over > 0 && !motion.lettersOpen && inward < WIDE * stage.dp)
                        return@awaitEachGesture letters(start.id, start.position, side, stage, feel)
                    motion.hideLetters()
                    if (over > 0 && motion.open < .02f) {
                        var pulled = over
                        var shown = false
                        verticalDrag(start.id) {
                            pulled += it.positionChange().y
                            it.consume()
                            if (shown) return@verticalDrag
                            motion.sink(pulled / (90 * stage.dp))
                            if (pulled > 40 * stage.dp) {
                                shown = true
                                feel.press()
                                context.showNotifications()
                                motion.sink()
                            }
                        }
                        scope.launch {
                            // The panel springs them back when it closes. If it never came, nothing else will.
                            if (shown) delay(700)
                            if (!visit.covered) motion.rise()
                        }
                        return@awaitEachGesture
                    }
                    motion.grab()
                    motion.drag(-over / stage.travel)
                    tracker.addPointerInputChange(start)
                    var opens = motion.past
                    val mine = verticalDrag(start.id) {
                        tracker.addPointerInputChange(it)
                        motion.drag(-it.positionChange().y / stage.travel)
                        it.consume()
                        if (motion.past == opens) return@verticalDrag
                        opens = motion.past
                        feel.step()
                    }
                    // Android takes the finger away for its home gesture, which is about to bring up search itself. With the list on its way already, it would put that away.
                    if (mine) motion.settle(-tracker.calculateVelocity().y / stage.travel) else motion.move(false)
                }
            },
    ) {
        Apart {
            Box(Modifier.fillMaxSize().modelled(home) { away }) {
                Box(
                    Modifier.fillMaxSize().seen(behind),
                ) {
                    Backdrop(picture, change, clockPalette, bareness, stage, page, { out.value }, lamp)
                    Far(air, stage, clockPalette)
                    Clock(visit, stage, clockPalette, picture, change, bareness, depth, lamp, choices)
                    Near(air, stage, clockPalette)
                    if (working) Glow(stage, page, apps.workPaused, sought)
                    Box(Modifier.fillMaxSize().nestedScroll(pull).faded(stage) { smooth(.1f, .4f, motion.open) }) {
                        AppList(found, top, pressed, typed, !atWork, sought, list, stretch, stage, page, taps, hits)
                        TopApps(top, false, { apps.latest }, sought, list, stretch, carry, lift, stage, colours)
                        if (working) WorkList(apps, atWork, visit.isHome, sought, workList, stretch, stage, page, taps)
                    }
                    // Above the list, which would otherwise take every touch while it is closed.
                    if (!motion.listOpen) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .combinedClickable(
                                    null,
                                    indication = null,
                                    onLongClickLabel = "Settings",
                                    onLongClick = { if (!motion.lettersOpen) motion.moveSettings(true) },
                                    onDoubleClick = lock.takeIf { Lock.allowed },
                                    onClick = motion::hideLetters,
                                )
                                .semantics {
                                    customActions = listOf(CustomAccessibilityAction("App list") { motion.move(true); true })
                                },
                        )
                        ClockTarget(visit, stage, lock.takeIf { Lock.allowed }) {
                            feel.lift()
                            motion.moveLook(true)
                        }
                        if (lesson == null) Ask(apps, visit.isHome, stage, colours.high) else Upper("Skip guide", stage, colours.high) { teach(null) }
                    }
                    Events(visit, lives, choices, stage, clockPalette)
                    LetterApps(groups, stage, page, taps)
                    if (motion.lookOpen) Box(Modifier.fillMaxSize().semantics { contentDescription = "Close" }.clickable(null, null) { motion.moveLook(false) })
                }
                Glass(behind, stage, colours, picture?.sharp != null || choices.bare(picture))
                Settled(air, stage)
                TopApps(top, true, { apps.latest }, sought, list, stretch, carry, lift, stage, colours)
                Letters(stage, page)
                Hints({ if (lesson == null) apps.certain(visit.now) else emptyList() }, apps, stage, palette, grip, ::start)
                if (!motion.listOpen && !motion.lettersOpen && !motion.lookOpen) DockTargets(top, pressed, stage, taps, carry)
                Search(query, field, stage, page, if (typed && !sure) query.text.toString() else null, elsewhere) {
                    hits.go(if (atWork) apps.work.firstOrNull() else found.firstOrNull()?.app, Rect(Offset(stage.column, stage.first), ICON / 2 * stage.dp), taps)
                }
                Shelf(apps, typed, stage, page, grip, ::start)
                SearchTarget(stage, feel)
                if (apps.work.isNotEmpty()) Door(stage, page, !typed, news)
                if (widgets.editing != null) Box(Modifier.fillMaxSize().clickable(null, null) { widgets.edit(null) })
                Floor(
                    pager, music, widgets, ids, extras, stage, palette,
                    open = { name, from -> apps.all.filter { it.packageName == name }.minByOrNull(App::work)?.let { taps.open(it, from) } },
                    add = { chosen = Page(widgets = true); motion.moveSettings(true) },
                    tell = { told = it },
                    closed = { dismissed = music.playing },
                )
                val changing by remember { derivedStateOf { motion.look > .01f && motion.open < .3f } }
                if (changing && hanging != null) Walls(hanging == true, pictures, apps.muzei, fitting, stage, palette, night, ::tell) { hanging = null }
                else if (changing) Editor(visit.now, choices, picture, depth, stage, palette, night, dusk, ::tell, fitting.keep) { hanging = system && pictures.night != null }
                if (!motion.listOpen && !motion.lettersOpen && !motion.lookOpen) Box(
                    Modifier
                        .offset { IntOffset((stage.slot(4) - stage.touch / 2).roundToInt(), (stage.dockY - stage.touch / 2).roundToInt()) }
                        .size(Dp(stage.touch / stage.dp))
                        .semantics { contentDescription = "Widgets"; selected = motion.cardOpen }
                        .clickable(null, null) {
                            feel.press()
                            motion.moveCard(!motion.cardOpen)
                            dismissed = !motion.cardOpen && music.playing
                        },
                )
            }
            lesson?.let { now ->
                Guide(now, stage, groups[motion.letter].orEmpty().size, typed, touched) {
                    teach(Lesson.entries.drop(now.ordinal + 1).firstOrNull { it != Lesson.App || apps.dock.isNotEmpty() })
                }
            }
            Menu(held, apps, choices, stage, if (motion.listOpen || motion.lettersOpen) page else palette, { app, it ->
                motion.moveMenu(false)
                if (apps.open(app, it, stage.held.pixels(), view.opening(stage.held))) visit.gone = true
            }, { chosen = Page(it); motion.moveSettings(true) }) { app, instead ->
                motion.moveMenu(false)
                scope.launch { apps.favourite(app, instead) }
            }
            Refuse(grip, apps, stage, if (motion.listOpen) page else palette) { told = it }
            Settings(apps, choices, pictures, music, widgets, { visit.arrivals }, chosen, stage, colours.page, home, night, files, { told = it }, {
                touched = false
                motion.moveSettings(false)
                teach(Lesson.Search)
            }, {
                hanging = it
                motion.moveSettings(false)
                motion.moveLook(true)
            }) { taps.open(it, stage.size.center.let { at -> Rect(at, 28 * stage.dp) }) }
            Setup(apps, choices, pictures, music, visit, colours.page) { asking = it }
            Told(told, stage, colours.page)
            Grow({ opening }, { grown.value }, corner, stage, if (motion.listOpen || motion.lettersOpen) page else palette)
        }
    }
}

/** Composed by itself. All in one piece, the launcher is longer than the tests can take apart. */
@Composable
private fun Apart(content: @Composable () -> Unit) = content()

/** Does [what] for every new [key]. As that is only read in here, nothing around it is composed again. */
@Composable
fun Each(key: () -> Any?, what: suspend CoroutineScope.() -> Unit) {
    LaunchedEffect(key(), block = what)
}

/** A finger on the edge: the alphabet comes out and the letter follows. */
private suspend fun AwaitPointerEventScope.letters(finger: PointerId, from: Offset, side: Int, stage: Stage, feel: Feel) {
    val motion = stage.motion
    fun follow(at: Offset) {
        // Reaching in for an app must not change the letter on the way.
        if (motion.letter != null && (if (side > 0) size.width - at.x else at.x) > REACH * stage.dp) return
        val i = stage.letterAt(at.y)
        if (stage.letters[i] == motion.letter) return
        feel.step()
        motion.point(stage.letters[i], i, stage.letterY(i))
    }
    motion.showLetters(side)
    follow(from)
    drag(finger) {
        it.consume()
        follow(it.position)
    }
    currentEvent.changes.find { it.id == finger }?.let { follow(it.position) }
    if (motion.letter == SEARCH) return motion.move(true)
    motion.letGo()
    // Felt as the drop falls into the rail.
    feel.land(140)
}

@Composable
private fun Search(
    query: androidx.compose.foundation.text.input.TextFieldState,
    field: FocusRequester,
    stage: Stage,
    palette: Palette,
    unknown: String?,
    elsewhere: List<Elsewhere>,
    go: () -> Unit,
) {
    val motion = stage.motion
    val there by remember { derivedStateOf { motion.listOpen || motion.open >= .01f } }
    if (!there) return
    val context = LocalContext.current
    val shown by animateFloatAsState(if (unknown != null && elsewhere.isNotEmpty()) 1f else 0f, spring(.55f, 420f))
    val active = motion.listOpen && !motion.tucked
    val hint = androidx.compose.ui.text.rememberTextMeasurer().let { it.measure("Search", Body) }
    Box(
        Modifier
            .graphicsLayer {
                translationY = stage.bar.center.y - size.height / 2
                // Clipping also keeps touches beside the glass for the rows behind it.
                shape = Span(stage.bar.left, stage.bar.right)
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
                // The bar is laid out like a row of the list. As it gathers into its bubble, the icon wipes the words away.
                val bar = stage.bar
                val gathered = stage.gathered.coerceIn(0f, 1f)
                val icon = lerp(stage.column, bar.right - bar.height / 2 - stage.door(), gathered)
                clipRect(left = icon + 16 * stage.dp, right = bar.right - maxOf(20f, stage.door() / stage.dp + 12) * stage.dp) {
                    this@drawWithContent.drawContent()
                    if (query.text.isEmpty()) drawText(
                        hint, palette.quiet, Offset(stage.words, (size.height - hint.size.height) / 2),
                        alpha = smooth(.4f, .9f, motion.open),
                    )
                }
                magnifier(icon, size.height / 2, 26 * stage.dp * smooth(.35f, .85f, motion.open), palette.text)
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        BasicTextField(
            query,
            Modifier.fillMaxWidth().padding(start = (MARGIN + ICON + GAP).dp, end = lerp(48f, 32f + 48 * elsewhere.size, shown).coerceAtLeast(48f).dp).focusRequester(field).semantics { contentDescription = "Search apps" },
            enabled = active,
            textStyle = Body.copy(color = palette.text),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Go),
            onKeyboardAction = { go() },
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(palette.ink),
        )
        if (shown > .01f) androidx.compose.foundation.layout.Row(Modifier.align(Alignment.CenterEnd).padding(end = 28.dp)) {
            for (it in elsewhere) Canvas(
                Modifier.size(48.dp, 56.dp).semantics { contentDescription = "Search with ${it.name}" }
                    .clickable(null, null, role = Role.Button) { it.search(context, unknown ?: return@clickable) },
            ) { it.draw(this, 30 * density * shown.coerceAtLeast(0f), palette) }
        }
    }
}

private data class Span(val left: Float, val right: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density) =
        Outline.Rectangle(Rect(left, 0f, right, size.height))
}

/** Search, waiting in its bubble. */
@Composable
private fun SearchTarget(stage: Stage, feel: Feel) {
    if (!stage.motion.listOpen || !stage.motion.tucked) return
    Box(
        Modifier
            .offset { stage.bar.run { IntOffset((left + height / 2 - 32 * stage.dp).roundToInt(), (center.y - 32 * stage.dp).roundToInt()) } }
            .size(64.dp)
            .semantics { contentDescription = "Search" }
            .clickable(null, null) {
                feel.press()
                stage.motion.untuck()
            },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ClockTarget(visit: Visit, stage: Stage, twice: (() -> Unit)?, hold: () -> Unit) {
    val context = LocalContext.current
    val motion = stage.motion
    if (stage.size.height == 0f || motion.lettersOpen) return
    Box(
        Modifier
            // Read here, and not above, or all of this would be made anew for every frame in which the clock moves.
            .layout { measurable, _ ->
                val edge = EDGE * stage.dp
                val at = stage.clock.run { copy(left = maxOf(left, edge), right = minOf(right, stage.size.width - edge)) }
                val placed = measurable.measure(Constraints.fixed(at.width.roundToInt().coerceAtLeast(0), at.height.roundToInt().coerceAtLeast(0)))
                layout(placed.width, placed.height) { placed.place(at.left.roundToInt(), at.top.roundToInt()) }
            }
            .semantics { contentDescription = android.text.format.DateFormat.getTimeFormat(context).format(visit.now) }
            .combinedClickable(null, null, onLongClickLabel = "Change the clock", onLongClick = hold, onDoubleClick = twice) { context.go(Intent(AlarmClock.ACTION_SHOW_ALARMS)) },
    )
}

/** The two things only the person can allow, one at a time, and gone once they have. */
@Composable
private fun Ask(apps: Apps, isHome: Boolean, stage: Stage, palette: Palette) {
    val context = LocalContext.current
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    val text = when {
        !isHome -> "Set as home app"
        !apps.usageAllowed -> "Show most used apps"
        else -> return
    }
    Upper(text, stage, palette) {
        if (!isHome) role.launch(context.getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_HOME))
        else if (!context.go(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, "package:${context.packageName}".toUri())))
            context.go(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
    }
}

/** Something to tap at the top of the home screen. */
@Composable
private fun Upper(text: String, stage: Stage, palette: Palette, act: () -> Unit) {
    if (!stage.motion.lettersOpen) BasicText(
        text,
        Modifier
            .graphicsLayer {
                translationY = stage.statusBar - stage.motion.open * stage.travel
                alpha = 1 - smooth(0f, .4f, stage.motion.look)
            }
            .clickable(null, null, role = Role.Button, onClick = act)
            .padding(horizontal = MARGIN.dp, vertical = 14.dp),
        Body.copy(color = palette.text),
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
        motion.surface()
        if (!pulling) return Velocity.Zero
        pulling = false
        motion.settle(-available.y / stage.travel)
        return available
    }
}

/** Touching this close to the side brings the alphabet at once. Pulling down does it from further in. */
private const val EDGE = 28
private const val WIDE = 76
private const val REACH = 110
/** How long the panel stays without a touch, in milliseconds. */
private const val IDLE = 10_000L
private const val GLANCE = 250L

private fun Rect.pixels() = PixelRect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())

/** A launcher that crashes stops being the home app, so nothing that fails to open may bring it down. */
fun Context.go(intent: Intent) = runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

/** There is no public call for this; every launcher does it this way. */
@SuppressLint("WrongConstant", "PrivateApi")
private fun Context.showNotifications() {
    val _ = runCatching { Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(getSystemService("statusbar")) }
}
