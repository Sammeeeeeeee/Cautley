package app.cautley

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.net.toUri
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch

/** What Settings opens at: the home screen in small, one of its rooms, an icon for one app, or only widgets. */
class Page(val app: App? = null, val widgets: Boolean = false, val room: Room? = null)

enum class Room { Weather, World, Icons, Widgets, Shelves, Looks, Search, Hidden, Choice, Gestures, Access, About, Source, Licence, Credits, Debugging }

/** The home screen steps back until all of it can be held, and whatever is touched there can be changed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Settings(
    apps: Apps, choices: Choices, pictures: Pictures, music: Music, widgets: Widgets, arrivals: () -> Int, page: Page,
    stage: Stage, palette: Palette, home: GraphicsLayer, night: Boolean, files: LookFiles, tell: (Note) -> Unit, guide: () -> Unit, hang: (Boolean) -> Unit, open: (App) -> Unit,
) {
    val context = LocalContext.current
    val motion = stage.motion
    val shown by remember { derivedStateOf { motion.settingsOpen || motion.settings >= .001f } }
    if (!shown) return
    if (page.sheet) return Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = (1 - motion.settings) * size.height
                shape = RoundedCornerShape((44 * (1 - motion.settings)).coerceAtLeast(0f).dp)
                clip = true
            }
            .background(palette.ground)
            .clickable(null, null) {},
    ) { if (page.app != null) Wardrobe(page.app, apps, choices, palette) { motion.moveSettings(false) } else Shelves(widgets, apps, palette) }

    val path = remember(page) { mutableStateListOf<Room>().apply { page.room?.let(::add) } }
    var licence by remember { mutableStateOf<Work?>(null) }
    val visits = arrivals()
    val grants = rememberGrants(apps, choices, pictures, music, visits)
    val inner by animateFloatAsState(if (path.isEmpty()) 0f else 1f, spring(.9f, 320f))
    fun back() {
        if (path.isNotEmpty()) path.removeAt(path.lastIndex)
    }
    if (path.isNotEmpty()) BackHandler(onBack = ::back)
    val see = pictures.of(night)?.sharp != null
    Box(Modifier.fillMaxSize().drawBehind { drawRect(palette.ground, alpha = if (see) 1f else smooth(0f, .6f, motion.settings)) }.clickable(null, null) {}) {
        Column(
            Modifier.fillMaxSize()
                .graphicsLayer { translationX = -inner * motion.settings * size.width * .3f }
                .then(if (path.isEmpty()) Modifier else Modifier.clearAndSetSemantics {})
                .verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding()
                .padding(start = MARGIN.dp, end = MARGIN.dp, top = 8.dp),
        ) {
            Row(Modifier.fillMaxWidth().rising(stage, 0), verticalAlignment = Alignment.CenterVertically) {
                BasicText("Settings", Modifier.weight(1f), Title.copy(color = palette.text))
                Daylight(choices.shade, palette) {
                    choices.shade = it
                    it.fall(context)
                }
            }
            Model(
                stage, palette, home, pictures.of(night), night, Modifier.padding(top = 14.dp, bottom = 16.dp).zIndex(1f),
                Part("Looks") { path += Room.Looks },
                Part("Wallpaper", if (night && pictures.night != null) ({ context.cautley.work.launch { pictures.remove(true) }; Unit }) else null) { hang(night) },
                Part("Clock") {
                    motion.moveSettings(false)
                    motion.moveLook(true)
                },
                Part("Icons") { path += Room.Icons },
            )
            Switches(apps, choices, grants, tell, stage, palette, Modifier.rising(stage, 1)) { if (pictures.of(night)?.sharp == null) tell(Note(Depth.NO_PHOTO)) }
            Spacer(Modifier.height(8.dp))
            FlowRow(Modifier.fillMaxWidth().rising(stage, 2), Arrangement.spacedBy(8.dp), maxItemsInEachRow = columns()) {
                val each = Modifier.weight(1f)
                Line("Weather options", palette, each) { path += Room.Weather }
                Line("World time", palette, each) { path += Room.World }
                Line("Widgets", palette, each) { path += Room.Widgets }
                Line("Search", palette, each) { path += Room.Search }
                Line("Hide and lock", palette, each) { path += Room.Hidden }
                Line("Gestures", palette, each) { path += Room.Gestures }
                Line("Permissions", palette, each) { path += Room.Access }
                Line("About", palette, each) { path += Room.About }
            }
        }
        AnimatedContent(
            path.toList(), Modifier.fillMaxSize().graphicsLayer { alpha = smooth(.35f, .95f, motion.settings) },
            transitionSpec = {
                val deeper = targetState.size > initialState.size
                ContentTransform(
                    slideInHorizontally(spring(.9f, 320f)) { if (deeper) it else -it * 3 / 10 },
                    slideOutHorizontally(spring(.9f, 320f)) { if (deeper) -it * 3 / 10 else it },
                    targetState.size.toFloat(), null,
                )
            },
            contentKey = { it.lastOrNull() },
        ) { at ->
            val room = at.lastOrNull() ?: return@AnimatedContent Spacer(Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(palette.ground).clickable(null, null) {}) {
                when (room) {
                    Room.Weather -> WeatherRoom(choices, context.cautley.forecast, palette, ::back)
                    Room.World -> WorldRoom(choices, palette, ::back)
                    Room.Icons -> IconRoom(apps, choices, visits, palette, ::back)
                    Room.Widgets -> WidgetRoom(widgets, choices, grants, palette, ::back, tell) { path += Room.Shelves }
                    Room.Shelves -> Shelves(widgets, apps, palette)
                    Room.Looks -> {
                        // What is on it is no part of a look, and would be in the way of its picture.
                        LaunchedEffect(motion.cardOpen) { if (motion.cardOpen) motion.moveCard(false) }
                        LookRoom(context.cautley.looks, files, choices, widgets, { home.photo(pictures.of(night).plain(night), stage) }, palette, ::back, tell) { motion.moveSettings(false) }
                    }
                    Room.Search -> SearchRoom(apps, choices, palette, ::back)
                    Room.Hidden -> HiddenRoom(apps, choices, palette, ::back, { path += Room.Choice }, open)
                    Room.Choice -> ChoiceRoom(apps, choices, palette)
                    Room.Gestures -> GestureRoom(palette, ::back, guide)
                    Room.Access -> AccessRoom(grants, palette, ::back)
                    Room.About -> AboutRoom(palette, ::back, path::add)
                    Room.Source -> SourceRoom(palette, ::back) { licence = it; path += Room.Licence }
                    Room.Licence -> licence?.let { LicenceRoom(it, palette, ::back) }
                    Room.Credits -> CreditRoom(palette, ::back)
                    Room.Debugging -> DebuggingRoom(apps, palette, ::back, tell)
                }
            }
        }
    }
}

/** Whether this comes up over the home screen, instead of the home screen making way for it. */
val Page.sheet get() = app != null || widgets

/** Comes in as the home screen makes room, one after another. */
fun Modifier.rising(stage: Stage, i: Int) = graphicsLayer {
    val t = smooth(.52f + i * .08f, .84f + i * .08f, stage.motion.settings)
    alpha = t
    translationY = (1 - t) * 48.dp.toPx()
}

@Composable
fun version(): String = LocalContext.current.run { remember { packageManager.getPackageInfo(packageName, 0).versionName.orEmpty() } }

/** The name of a room and the way out of it, over what is in it. */
@Composable
fun Hall(name: String, palette: Palette, back: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(modifier.fillMaxSize().statusBarsPadding()) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp).height(68.dp).padding(horizontal = MARGIN.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.offset(x = (-14).dp).size(48.dp).back(back)) { arrow(palette.text) }
        BasicText(name, Modifier.weight(1f), Title.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = 1, autoSize = TextAutoSize.StepBased(18.sp, Title.fontSize))
    }
    content()
}

/** A line that leads somewhere. */
@Composable
fun Line(name: String, palette: Palette, modifier: Modifier = Modifier, go: () -> Unit) = Row(
    modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(null, null, role = Role.Button, onClick = go),
    verticalAlignment = Alignment.CenterVertically,
) {
    BasicText(name, Modifier.weight(1f).padding(end = 12.dp), Body.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = 1)
}

/** Something Android only lets the person allow. */
class Grant(
    val name: String, val given: Boolean,
    /** Whether Android may keep it from an app that came from a file. */
    val guarded: Boolean = false,
    val ask: () -> Unit,
)

class Grants(
    val home: Grant, val usage: Grant, val notices: Grant, val calendar: Grant, val tasks: Grant?, val people: Grant?, val lock: Grant, val files: Grant?,
    /** Asks to see who there is, which can be refused. */
    val meet: () -> Unit,
) {
    val all get() = listOfNotNull(home, usage, notices, calendar, tasks, people, lock, files)
}

@Composable
fun rememberGrants(apps: Apps, choices: Choices, pictures: Pictures, music: Music, visits: Int): Grants {
    val context = LocalContext.current
    // Android asks in front of the launcher, which then never counts as having been away.
    var asked by remember { mutableIntStateOf(0) }
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { asked++ }
    val calendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        asked++
        choices.events = it
        if (!it) context.details()
    }
    val tasks = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked++
        choices.tasks = true in it.values
        if (!choices.tasks) context.details()
    }
    // Somebody who said no to the switch meant it. Here it is asked for by name.
    var insists by remember { mutableStateOf(false) }
    val people = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        asked++
        if (!it && insists) context.details()
    }
    val roles = remember { context.getSystemService(RoleManager::class.java) }
    val isHome = remember(visits, asked) { roles.isRoleHeld(RoleManager.ROLE_HOME) }
    val mayRead = remember(visits, asked) { context.may(Manifest.permission.READ_CALENDAR) }
    val mayMeet = remember(visits, asked) { context.may(Manifest.permission.READ_CONTACTS) }
    val mayLock = remember(visits, asked, Lock.allowed) { Lock.allowed(context) }
    val lists = remember(visits, asked) { Tasks.here(context).associateWith { context.may(it.leave) } }
    // Only a wallpaper set in Android needs this. One chosen here is ours to read, and Muzei shows its own to anyone.
    val foreign = !pictures.muzei && pictures.of(isSystemInDarkTheme())?.let { it.sharp == null || pictures.day == null } == true
    return Grants(
        Grant("Home app", isHome) {
            if (isHome) context.go(Intent(Settings.ACTION_HOME_SETTINGS)) else role.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))
        },
        Grant("Most used apps", apps.usageAllowed, guarded = Build.VERSION.SDK_INT >= 35) {
            if (!context.go(context.own(Settings.ACTION_USAGE_ACCESS_SETTINGS))) context.go(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        },
        Grant("Notifications", music.allowed, guarded = true, context::askForNotices),
        Grant("Calendar", mayRead) {
            if (mayRead) context.details() else calendar.launch(Manifest.permission.READ_CALENDAR)
        },
        if (lists.isEmpty()) null else Grant("Tasks", true in lists.values) {
            if (true in lists.values) context.details() else tasks.launch(lists.keys.map(Tasks::leave).toTypedArray())
        },
        if (!choices.smart) null else Grant("Contacts", mayMeet) {
            insists = true
            if (mayMeet) context.details() else people.launch(Manifest.permission.READ_CONTACTS)
        },
        Grant("Double tap to lock", mayLock, guarded = true) { context.go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
        if (!foreign) null else Grant("Wallpaper", pictures.readable) {
            if (!context.go(context.own(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION))) context.go(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        },
        meet = {
            insists = false
            if (!mayMeet) people.launch(Manifest.permission.READ_CONTACTS)
        },
    )
}

private fun Context.own(page: String) = Intent(page, "package:$packageName".toUri())
/** Where a permission can be given or taken back by hand. */
fun Context.details() = go(own(Settings.ACTION_APPLICATION_DETAILS_SETTINGS))

/** Large words need the whole width. */
@Composable
fun columns() = if (LocalDensity.current.fontScale < 1.3f) 2 else 1

/** Everything that is simply there or not. The model above shows what it does. What this phone has no use for is left out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Switches(apps: Apps, choices: Choices, grants: Grants, tell: (Note) -> Unit, stage: Stage, palette: Palette, modifier: Modifier, needsPhoto: () -> Unit) = FlowRow(
    modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), maxItemsInEachRow = columns(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tilts = remember { Tilt.sensor(context) != null }
    val each = Modifier.weight(1f)
    // What does nothing while the phone saves its battery.
    val rests = if (Thrift.on) "Disabled by power saving" else null
    fun explain(why: String) = tell(Note(why))
    Switch("Calendar", choices.events, grants.calendar, palette, each, DrawScope::diary) { choices.events = it }
    if (grants.tasks != null) Switch("Tasks", choices.tasks, grants.tasks, palette, each, DrawScope::ticked) { choices.tasks = it }
    Switch("Alarm", choices.alarm, null, palette, each, DrawScope::alarm) { choices.alarm = it }
    if (Live.there) Switch("Live updates", choices.live, grants.notices, palette, each, DrawScope::underway) { choices.live = it }
    Switch("Notification badges", choices.counts, grants.notices, palette, each, DrawScope::bubble) { choices.counts = it }
    Switch("Weather", choices.weather, null, palette, each, DrawScope::sleet) { choices.weather = it }
    Switch("Dynamic Lighting", choices.sun, null, palette, each, DrawScope::sunset, why = rests, tell = ::explain) {
        choices.sun = it
        if (it) needsPhoto()
    }
    if (tilts) Switch("Depth Tilt", choices.tilt, null, palette, each, DrawScope::layers, why = rests, tell = ::explain) {
        choices.tilt = it
        if (it) needsPhoto()
    }
    Switch("Intelligent dock", choices.suggests, null, palette, each, DrawScope::docked) {
        // Even if the page is left meanwhile.
        scope.launch(NonCancellable) { apps.suggest(it) }
        if (it && apps.full) tell(Note("Your favourites fill the dock"))
    }
    Switch("Intelligent actions", choices.errands, grants.notices, palette, each, DrawScope::pills) { scope.launch(NonCancellable) { apps.plan(it) } }
    Switch("Smart search", choices.smart, null, palette, each, DrawScope::seeker) {
        choices.smart = it
        if (it) grants.meet()
    }
}

/** Without leave it is wanted all the same, and comes on as soon as Android allows it. As long as it makes no difference it is not [able] to change, and grey. If there is a reason [why], a tap tells it. */
@Composable
fun Switch(
    name: String, on: Boolean, grant: Grant?, palette: Palette, modifier: Modifier, sign: DrawScope.(Color, Float) -> Unit,
    able: Boolean = true, why: String? = null, tell: (String) -> Unit = {}, choose: (Boolean) -> Unit,
) {
    val barred = grant?.given == false
    Switch(name, on && !barred, able, why, tell, palette, modifier, sign) {
        choose(it || barred)
        if (barred) grant.ask()
    }
}

/** All of it is the switch: the knob crosses over and the words change sides. */
@Composable
private fun Switch(
    name: String, on: Boolean, able: Boolean, why: String?, tell: (String) -> Unit, palette: Palette, modifier: Modifier, sign: DrawScope.(Color, Float) -> Unit, change: (Boolean) -> Unit,
) {
    val feel = LocalFeel.current
    val at by animateFloatAsState(if (on) 1f else 0f, spring(.68f, 380f))
    val clear by animateFloatAsState(if (able && why == null) 1f else .4f, spring(1f, 500f))
    val ink = lerp(palette.text, palette.ink, ((clear - .4f) / .6f).coerceIn(0f, 1f))
    val over = ink.over
    Box(
        modifier.heightIn(min = 52.dp).graphicsLayer { alpha = clear }
            .semantics { if (why != null) stateDescription = why }
            .toggleable(on, null, null, able, Role.Switch) {
                feel.turn(it && why == null)
                if (why == null) change(it) else tell(why)
            }
            .drawBehind { drawRoundRect(lerp(palette.text.copy(alpha = .07f), ink, at.coerceIn(0f, 1f)), cornerRadius = CornerRadius(26.dp.toPx())) },
        Alignment.CenterStart,
    ) {
        BasicText(
            name, Modifier.padding(top = 6.dp, bottom = 6.dp, end = 66.dp).graphicsLayer { translationX = lerp(54f, 16f, at).dp.toPx() },
            Label, overflow = TextOverflow.Ellipsis, maxLines = 2, color = { lerp(palette.text, over, at.coerceIn(0f, 1f)) },
        )
        Canvas(Modifier.matchParentSize()) {
            val r = 21.5f * density
            val x = lerp(26 * density, size.width - 26 * density, at)
            // It stretches on the way across.
            val stretch = (4 * at * (1 - at)).coerceAtLeast(0f) * 10 * density
            drawRoundRect(Color.White, Offset(x - r - stretch / 2, center.y - r), Size(2 * r + stretch, 2 * r), CornerRadius(r))
            translate(x - center.x) { sign(lerp(Color(0xFF6E6E76), if (ink.luminance() > .5f) Color(0xFF17171B) else ink, at.coerceIn(0f, 1f)), at) }
        }
    }
}

/** For words on the ink. */
val Palette.over get() = ink.over
private val Color.over get() = if (luminance() > .32f) Color(0xFF17171B) else Color.White
