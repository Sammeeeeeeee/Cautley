package app.cautley

import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SAID = mapOf(ONE to "Single colour", REAL to "Original", OWN to "App colour", TILE to "Pastel")

@Composable
fun rememberStyleName(style: String): String = LocalContext.current.let { context -> remember(style) { SAID[style] ?: Pack.label(context, style) } }

/** Room at the end of a page for the bar at the bottom of the screen. */
@Composable
fun ending() = PaddingValues(start = MARGIN.dp, end = MARGIN.dp, top = 8.dp, bottom = MARGIN.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())

/** Every style worn by the person's own apps, for the home screen and for the list. */
@Composable
fun IconRoom(apps: Apps, choices: Choices, visits: Int, palette: Palette, back: () -> Unit) = Hall("Icons", palette, back) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val feel = LocalFeel.current
    var list by remember { mutableStateOf(false) }
    val packs = remember(visits) { Pack.installed(context) }
    val models = remember(apps.dock, apps.used) { (apps.dock + apps.used).distinctBy(App::id).take(5) }
    val chosen = if (list) choices.listIcons else choices.homeIcons
    Either("Home screen", "App list", list, palette, Modifier.padding(horizontal = MARGIN.dp, vertical = 8.dp)) { list = it }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ending(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(STYLES + packs, key = { it }) { style ->
            val name = rememberStyleName(style)
            val on by animateFloatAsState(if (style == chosen) 1f else 0f, spring(.6f, 600f))
            Column(
                Modifier.fillMaxWidth()
                    .drawBehind { drawRoundRect(lerp(palette.text.copy(alpha = .05f), palette.ink.copy(alpha = .22f), on.coerceIn(0f, 1f)), cornerRadius = CornerRadius(28.dp.toPx())) }
                    .selectable(style == chosen, null, null, role = Role.RadioButton) {
                        feel.press()
                        if (list) choices.listIcons = style else choices.homeIcons = style
                        // Even if the page is left meanwhile.
                        scope.launch(NonCancellable) { apps.draw() }
                    }
                    .padding(top = 14.dp, bottom = 12.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                    for (i in 0 until 5) {
                        val app = models.getOrNull(i)
                        val art by produceState<Art?>(null, app, style) { value = app?.let { apps.worn(it, style) } }
                        Canvas(Modifier.weight(1f).height(48.dp)) { art?.draw(this, center.x, center.y, (42 + 4 * on) * density, palette) }
                    }
                }
                BasicText(name, Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp), Label.copy(color = palette.text, textAlign = TextAlign.Center), overflow = TextOverflow.Ellipsis, maxLines = 1)
            }
        }
        item { Line("Get icon packs", palette) { context.go(Intent(Intent.ACTION_VIEW, "market://search?q=icon pack&c=apps".toUri())) } }
    }
}

/** One of two, with a knob that goes to whichever it is. */
@Composable
private fun Either(first: String, second: String, other: Boolean, palette: Palette, modifier: Modifier, choose: (Boolean) -> Unit) {
    val feel = LocalFeel.current
    val at by animateFloatAsState(if (other) 1f else 0f, spring(.72f, 420f))
    Row(
        modifier.fillMaxWidth().height(48.dp).drawBehind {
            drawRoundRect(palette.text.copy(alpha = .07f), cornerRadius = CornerRadius(center.y))
            val inset = 4 * density
            val wide = size.width / 2 - inset
            drawRoundRect(palette.ink, Offset(lerp(inset, center.x, at), inset), Size(wide, size.height - 2 * inset), CornerRadius(center.y))
        },
    ) {
        for ((name, it) in listOf(first to false, second to true)) Box(
            Modifier.weight(1f).height(48.dp).selectable(other == it, null, null, role = Role.Tab) {
                if (other != it) feel.step()
                choose(it)
            },
            Alignment.Center,
        ) { BasicText(name, style = Label.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, color = { lerp(palette.text, palette.over, (if (it) at else 1 - at).coerceIn(0f, 1f)) }) }
    }
}

@Composable
fun WidgetRoom(widgets: Widgets, choices: Choices, grants: Grants, palette: Palette, back: () -> Unit, tell: (Note) -> Unit, add: () -> Unit) = Hall("Widgets", palette, back) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ending()) {
        item("music") {
            Switch("Open player when music starts", choices.music, grants.notices, palette, Modifier.animateItem().padding(bottom = 12.dp).fillMaxWidth(), DrawScope::bars) { choices.music = it }
        }
        items(choices.widgets.keys.toList(), key = { it }) { id ->
            val name = remember(id) { widgets.info(id)?.let(widgets::label) ?: "Widget" }
            Row(Modifier.animateItem().fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText(name, Modifier.weight(1f), Body.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = 1)
                Canvas(Modifier.offset(x = 14.dp).size(48.dp).semantics { contentDescription = "Remove $name" }.clickable(null, null) { tell(widgets.remove(id)) }) { cross(palette.quiet) }
            }
        }
        item("add") { BasicText("Add widget", Modifier.animateItem().fillMaxWidth().clickable(null, null, role = Role.Button, onClick = add).padding(vertical = 18.dp), Body.copy(color = palette.ink, fontWeight = FontWeight.SemiBold)) }
    }
}

/** Where to take what is typed, when it is no app. */
@Composable
fun SearchRoom(apps: Apps, choices: Choices, palette: Palette, back: () -> Unit) = Hall("Search", palette, back) {
    val feel = LocalFeel.current
    val all = rememberElsewhere(apps)
    val chosen = all.chosen(choices).map(Elsewhere::id)
    BasicText("Choose up to $PLACES_TO_SEARCH", Modifier.padding(horizontal = MARGIN.dp, vertical = 8.dp), Body.copy(color = palette.quiet))
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ending()) {
        items(all, key = Elsewhere::id) { it ->
            val mine = it.id in chosen
            val free = mine || chosen.size < PLACES_TO_SEARCH
            val on by animateFloatAsState(if (mine) 1f else 0f, spring(1f, 500f))
            val clear by animateFloatAsState(if (free) 1f else .4f, spring(1f, 500f))
            Row(
                Modifier.fillMaxWidth().height(68.dp).graphicsLayer { alpha = clear }.toggleable(mine, null, null, free, Role.Checkbox) { _ ->
                    feel.press()
                    choices.elsewhere = if (mine) chosen - it.id else chosen + it.id
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(ICON.dp)) { it.draw(this, if (it.app == null) 30 * density else size.width, palette) }
                BasicText(it.name, Modifier.weight(1f).padding(horizontal = GAP.dp), Body.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = 1)
                Canvas(Modifier.size(28.dp)) {
                    drawCircle(palette.faint, 13 * density, style = Stroke(2 * density), alpha = 1 - on)
                    drawCircle(palette.ink, 14 * density * on)
                    if (on > 0) tick(palette.over, on)
                }
            }
        }
    }
}

/** Every look that was saved, and room for one more. Tapped, everything is as it was. */
@Composable
fun LookRoom(
    looks: Looks, files: LookFiles, choices: Choices, widgets: Widgets, photo: () -> Bitmap, palette: Palette, back: () -> Unit, tell: (Note) -> Unit, leave: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val feel = LocalFeel.current
    var busy by remember { mutableStateOf(false) }
    fun once(or: String = "This look can’t be opened", what: suspend () -> Unit) {
        if (busy) return
        busy = true
        feel.press()
        // Half a look would be worse than none, even if the page is left meanwhile.
        scope.launch(NonCancellable) {
            runCatching { what() }.onFailure { tell(Note(or)) }
            busy = false
        }
    }
    var asked by remember { mutableStateOf<Swap?>(null) }
    /** The look to put in a file, once it is clear what of it. */
    var going by remember { mutableStateOf<Look?>(null) }
    suspend fun wear(look: Look) {
        looks.wear(look)
        leave()
        look.widgets?.let(widgets::bring)
        widgets.sweep()
    }
    Box(Modifier.fillMaxSize()) {
        Hall("Looks", palette, back, if (asked == null && going == null) Modifier else Modifier.clearAndSetSemantics {}) {
            LazyVerticalGrid(
                GridCells.Fixed(2), Modifier.fillMaxSize().imePadding(), contentPadding = ending(),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(looks.all, key = Look::id) { look ->
                    val image by imageOf(look)
                    val worn = look == looks.worn
                    Column(Modifier.animateItem()) {
                        Phone(palette, Modifier.semantics { contentDescription = look.name; selected = worn }.clickable(null, null, role = Role.Button) {
                            once { if (looks.saved(look)) wear(look) else asked = Swap(runCatching(photo).getOrNull(), looks.worn, look) }
                        }, worn) { image?.let { cover(it, size) } }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Canvas(Modifier.offset(x = (-14).dp).size(48.dp).semantics { contentDescription = "Save ${look.name} to a file" }.clickable(null, null, !files.busy) { once { if (looks.hides(look)) going = look else files.save(look, true) } }.padding(14.dp)) { tray(palette.soft) }
                            BasicTextField(
                                look.name, { look.name = it }, Modifier.weight(1f).semantics { contentDescription = "Name" },
                                textStyle = Label.copy(color = palette.text, textAlign = TextAlign.Center), singleLine = true, cursorBrush = SolidColor(palette.ink),
                            )
                            Canvas(Modifier.offset(x = 14.dp).size(48.dp).semantics { contentDescription = "Remove ${look.name}" }.clickable(null, null) { tell(looks.remove(look, widgets::sweep)) }) { cross(palette.soft) }
                        }
                        DisposableEffect(look) {
                            val was = look.name
                            onDispose { if (look.name != was) looks.name(look) }
                        }
                    }
                }
                item("new") {
                    Tile("Save this look", palette, Modifier.animateItem(), { once("Your look can’t be saved") { check(looks.save(photo())) } }) {
                        val arm = 9 * density
                        drawLine(palette.text, center - Offset(arm, 0f), center + Offset(arm, 0f), 2 * density, StrokeCap.Round)
                        drawLine(palette.text, center - Offset(0f, arm), center + Offset(0f, arm), 2 * density, StrokeCap.Round)
                    }
                }
                item("file") {
                    Tile("Add from a file", palette, Modifier.animateItem(), files.open.takeIf { !files.busy }) {
                        val wide = 22 * density
                        inset((size.width - wide) / 2, (size.height - wide) / 2) { folder(palette.text) }
                    }
                }
                item("others", { GridItemSpan(maxLineSpan) }) {
                    Column {
                        if (Build.MANUFACTURER.equals("samsung", true)) BasicText("Modes and Routines can switch looks: choose an action of the app Cautley.", Modifier.padding(bottom = 14.dp), Label.copy(color = palette.quiet))
                        Switch("Let other apps change Cautley", choices.others, null, palette, Modifier.fillMaxWidth(), DrawScope::exchange) { choices.others = it }
                    }
                }
            }
        }
        First(asked, palette, { asked = null }) { change, now ->
            asked = null
            once {
                val done = when (now) {
                    Now.Lost -> true
                    Now.Saved -> looks.save(change.now ?: photo())
                    Now.Kept -> looks.update(change.from!!, change.now ?: photo())
                }
                if (!done) tell(Note("Your look can’t be saved"))
                else if (now == Now.Kept && change.from == change.to) tell(Note("Updated"))
                else wear(change.to)
            }
        }
        Whole(going, palette, { going = null }) { look, whole ->
            going = null
            files.save(look, whole)
        }
    }
}

/** What is here [now], the look it came [from], if any, and the one [to] take its place. */
private class Swap(val now: Bitmap?, val from: Look?, val to: Look)

/** What becomes of what is here now: nothing, a look of its own, or a part of the one it came from. */
private enum class Now { Lost, Saved, Kept }

/** Asks what to do with what is here before a look takes its place. Anywhere else is a no to all of it. */
@Composable
private fun First(asked: Swap?, palette: Palette, close: () -> Unit, choose: (Swap, Now) -> Unit) {
    fun Look.called() = name.trim().ifEmpty { "look" }
    Card(asked, { if (it.from == it.to) "Update ${it.to.called()} with your changes?" else "Save your current look first?" }, palette, close, {
        fun answer(says: String, now: Now) = Answer(says) { choose(it, now) }
        when (it.from) {
            null -> listOf(answer("Don’t save", Now.Lost), answer("Save", Now.Saved))
            it.to -> listOf(answer("Discard", Now.Lost), answer("Update", Now.Kept))
            else -> listOf(answer("Don’t save", Now.Lost), answer("Save as new", Now.Saved), answer("Update ${it.from.called()}", Now.Kept))
        }
    }) { change ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val image = remember(change) { change.now?.asImageBitmap() }
                Phone(palette) { image?.let { cover(it, size) } }
                Under("Now", palette)
            }
            Canvas(Modifier.padding(bottom = 54.dp).size(24.dp)) { rotate(180f) { arrow(palette.soft) } }
            Column(Modifier.weight(1f)) {
                val image by imageOf(change.to)
                Phone(palette) { image?.let { cover(it, size) } }
                Under(change.to.name, palette)
            }
        }
    }
}

/** Asks whether a file of a look should say which apps are hidden. */
@Composable
private fun Whole(asked: Look?, palette: Palette, close: () -> Unit, choose: (Look, Boolean) -> Unit) =
    Card(asked, { "Include your hidden apps?" }, palette, close, { listOf(Answer("Leave out") { choose(it, false) }, Answer("Include") { choose(it, true) }) }) {}

private class Answer(val says: String, val act: () -> Unit)

/** Comes up from below with a question about something, [asked], and stays while it goes away again. The last of the [answers] is the one to expect. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T : Any> Card(
    asked: T?, question: (T) -> String, palette: Palette, close: () -> Unit, answers: (T) -> List<Answer>, about: @Composable (T) -> Unit,
) {
    val up by animateFloatAsState(if (asked == null) 0f else 1f, spring(.86f, 420f))
    var last by remember { mutableStateOf(asked) }
    if (asked != null) last = asked
    val it = last ?: return
    if (asked == null && up < .01f) return
    if (asked != null) BackHandler(onBack = close)
    // A name that changes meanwhile changes nothing here.
    val (title, choices) = remember(it) { question(it) to answers(it) }
    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = .45f * up.coerceIn(0f, 1f)) }.clickable(null, null, asked != null, onClick = close), Alignment.BottomCenter) {
        Column(
            Modifier.graphicsLayer { translationY = (1 - up) * size.height * 1.1f }
                .navigationBarsPadding().padding(8.dp).widthIn(max = 480.dp).fillMaxWidth()
                .background(lerp(palette.ground, Color.White, if (palette.dark) .07f else .8f), RoundedCornerShape(36.dp))
                .clickable(null, null) {}.semantics { paneTitle = title }
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BasicText(title, Modifier.padding(top = 6.dp, bottom = 22.dp), Body.copy(color = palette.text, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center))
            about(it)
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), maxItemsInEachRow = columns()) {
                for (answer in choices) Press(answer.says, answer === choices.last(), palette, Modifier.weight(1f)) { if (asked != null) answer.act() }
            }
        }
    }
}

@Composable
private fun Under(name: String, palette: Palette) =
    BasicText(name, Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 22.dp), Label.copy(color = palette.text, textAlign = TextAlign.Center), overflow = TextOverflow.Ellipsis, maxLines = 1)

/** Something to press, the [first] of them in colour. */
@Composable
private fun Press(name: String, first: Boolean, palette: Palette, modifier: Modifier, act: () -> Unit) = Box(
    modifier.heightIn(min = 52.dp).background(if (first) palette.ink else palette.text.copy(alpha = .07f), RoundedCornerShape(26.dp)).clickable(null, null, role = Role.Button, onClick = act),
    Alignment.Center,
) { BasicText(name, Modifier.padding(horizontal = 16.dp), Label.copy(color = if (first) palette.over else palette.text, fontWeight = FontWeight.SemiBold), overflow = TextOverflow.Ellipsis, maxLines = 1) }

/** The picture of a look, once it has been read. */
@Composable
private fun imageOf(look: Look) = produceState<ImageBitmap?>(null, look) { 
    value = withContext(Dispatchers.IO) {
        val file = look.image ?: return@withContext null
        // A wallpaper is much bigger than this.
        opened(file, if (file.name == Look.IMAGE) 1 else 4)?.asImageBitmap()
    }
 }

/** As quiet, but solid, for lines that cross. */
private val Palette.soft get() = lerp(ground, text, .6f)

/** Into a file. */
private fun DrawScope.tray(colour: Color) {
    val wide = size.width
    val line = wide * LINE
    fun at(x: Float, y: Float) = Offset(x * wide, y * wide)
    drawLine(colour, at(.5f, .08f), at(.5f, .62f), line, StrokeCap.Round)
    for (x in listOf(.28f, .72f)) drawLine(colour, at(x, .4f), at(.5f, .62f), line, StrokeCap.Round)
    drawPath(Path().apply {
        moveTo(wide * .1f, wide * .64f)
        lineTo(wide * .1f, wide * .9f)
        lineTo(wide * .9f, wide * .9f)
        lineTo(wide * .9f, wide * .64f)
    }, colour, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** What another look could come from. */
@Composable
private fun Tile(name: String, palette: Palette, modifier: Modifier, act: (() -> Unit)?, sign: DrawScope.() -> Unit) =
    Column(modifier.graphicsLayer { alpha = if (act == null) .4f else 1f }.clickable(null, null, act != null, role = Role.Button) { act?.invoke() }) {
        Phone(palette, screen = sign)
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), Alignment.Center) { BasicText(name, style = Label.copy(color = palette.text)) }
    }

private fun DrawScope.folder(colour: Color) {
    val wide = size.width
    fun Path.to(x: Float, y: Float) = lineTo(x * wide, y * wide)
    drawPath(Path().apply {
        moveTo(.04f * wide, .84f * wide)
        to(.04f, .14f)
        to(.38f, .14f)
        to(.5f, .28f)
        to(.96f, .28f)
        to(.96f, .84f)
        close()
    }, colour, style = Stroke(2 * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** The outline of a phone, as tall as there is room for, and what is on it. The one that is [worn] is in colour. */
@Composable
private fun Phone(palette: Palette, modifier: Modifier = Modifier, worn: Boolean = false, screen: DrawScope.() -> Unit) = Canvas(modifier.fillMaxWidth().aspectRatio(.72f)) {
    val wide = size.height * .47f
    inset((size.width - wide) / 2, 0f) {
        val shape = Path().apply { addRoundRect(RoundRect(size.toRect().deflate(1.5f * density), CornerRadius(wide * .23f))) }
        drawPath(shape, palette.text.copy(alpha = .05f))
        clipPath(shape) { inset(3 * density) { screen() } }
        drawPath(shape, if (worn) palette.ink else lerp(palette.ground, palette.text, .16f), style = Stroke(3 * density))
    }
}

/** Finds out what is locked, once for every list of apps. While somebody [follows] it, also after every return: Android asks in front of the launcher before it locks an app. */
@Composable
fun Locks(apps: Apps, follows: Boolean) {
    val scope = rememberCoroutineScope()
    val asked = remember { arrayOf(emptyList<App>()) }
    val all = apps.all
    LifecycleResumeEffect(all, follows) {
        val look = if (follows || asked[0] !== all) scope.launch {
            apps.seeLocks()
            asked[0] = all
        } else null
        onPauseOrDispose {
            look?.cancel()
            if (!follows) apps.sure = false
        }
    }
}

/** The home screen only follows it for what it suggests, for the blinds, and for what apps say is going on. */
@Composable
fun Locks(apps: Apps, choices: Choices) = Locks(apps, choices.suggests || choices.errands || choices.blinds && Blinds.there || Notices.lives.isNotEmpty())

/** What is hidden or locked. */
val Apps.away get() = hidden.map(App::id).toSet() + locks.filterValues { it }.keys

/** What is hidden or locked. What no longer is stays until the page is opened again, in case of a slip. */
@Composable
fun HiddenRoom(apps: Apps, choices: Choices, palette: Palette, back: () -> Unit, add: () -> Unit, open: (App) -> Unit) = Hall("Hide and lock", palette, back) {
    Locks(apps, true)
    val first = remember { HashSet<String>() }
    val shown = remember(apps.hidden, apps.all, apps.locks) { first += apps.away; apps.named.filter { it.id in first } }
    Blinds(choices.blinds && shown.any { it.id in apps.away })
    if (apps.locks.isEmpty()) BasicText("This phone can’t lock apps yet", Modifier.padding(horizontal = MARGIN.dp, vertical = 8.dp), Body.copy(color = palette.quiet))
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ending()) {
        if (Blinds.there) item("blinds") {
            Switch("Privacy display", choices.blinds, null, palette, Modifier.padding(bottom = 12.dp).fillMaxWidth(), DrawScope::blinds) { choices.blinds = it }
        }
        items(shown, key = { it.id }) { Keep(it, apps, palette, Modifier.animateItem().clickable(null, null) { open(it) }) }
        item("add") {
            Row(Modifier.animateItem().fillMaxWidth().height(68.dp).clickable(null, null, role = Role.Button, onClick = add), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(ICON.dp)) {
                    drawRoundRect(palette.ink.copy(alpha = .14f), cornerRadius = CornerRadius(size.width * .3f))
                    rotate(45f) { cross(palette.ink) }
                }
                BasicText("Add apps", Modifier.padding(horizontal = GAP.dp), Body.copy(color = palette.ink, fontWeight = FontWeight.SemiBold))
            }
        }
    }
}

/** Every other app, to hide or lock. */
@Composable
fun ChoiceRoom(apps: Apps, choices: Choices, palette: Palette) = Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
    Locks(apps, true)
    val query = rememberTextFieldState()
    val typed = query.text.toString()
    val first = remember { apps.away }
    val shown = remember(apps.hidden, apps.all, typed) { search(apps.named.filter { it.id !in first }, typed) }
    Blinds(choices.blinds && shown.any { it.id in apps.away })
    Seek("Search apps", query, palette) { magnifier(center.x, center.y, 26 * density, palette.text) }
    if (shown.isEmpty()) return@Column Empty(palette)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ending()) {
        items(shown, key = { it.id }) { Keep(it, apps, palette, Modifier.animateItem()) }
    }
}

/** An app, and whether it is locked and hidden. A tap on either turns it around. */
@Composable
private fun Keep(app: App, apps: Apps, palette: Palette, modifier: Modifier) = Row(modifier.fillMaxWidth().height(68.dp), verticalAlignment = Alignment.CenterVertically) {
    val scope = rememberCoroutineScope()
    val feel = LocalFeel.current
    val hidden = app in apps.hidden
    val locked = apps.locks[app.id]
    Canvas(Modifier.size(ICON.dp)) { app.list?.draw(this, center.x, center.y, size.width, palette) }
    BasicText(app.name, Modifier.weight(1f).padding(horizontal = GAP.dp), Body.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = 1)
    if (locked != null && Build.VERSION.SDK_INT >= 37) Sign(if (locked) "Unlock ${app.name}" else "Lock ${app.name}", locked, palette, { lock(it, open = !locked) }) {
        feel.press()
        apps.lock(app, !locked)
    } else Sign("Lock ${app.name}", false, palette, { lock(it, open = true) }, null)
    Sign(if (hidden) "Show ${app.name}" else "Hide ${app.name}", hidden, palette, { eye(it, shut = hidden) }) {
        feel.press()
        scope.launch { apps.hide(app, !hidden) }
    }
}

/** How something is, which a [tap] turns around, or it is grey. */
@Composable
private fun Sign(does: String, on: Boolean, palette: Palette, sign: DrawScope.(Color) -> Unit, tap: (() -> Unit)?) = Canvas(
    Modifier.offset(x = 13.dp).size(48.dp).semantics { contentDescription = does }.clickable(null, null, tap != null, role = Role.Button) { tap?.invoke() }.padding(13.dp),
) { sign(if (tap == null) palette.barred else if (on) palette.ink else palette.quiet) }

/** What works only if Android allows it. */
@Composable
fun AccessRoom(grants: Grants, palette: Palette, back: () -> Unit) = Hall("Permissions", palette, back) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ending()) {
        items(grants.all, key = { it.name }) { grant ->
            Allowing(grant, palette)
        }
    }
}

/** One of them, and whether Android allows it. */
@Composable
fun Allowing(grant: Grant, palette: Palette) {
    val on by animateFloatAsState(if (grant.given) 1f else 0f, spring(1f, 500f))
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.clickable(null, null, role = Role.Button, onClick = grant.ask).heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(grant.name, Modifier.weight(1f).padding(end = 16.dp), Body.copy(color = palette.text))
        if (grant.given) Canvas(Modifier.size(28.dp).semantics { contentDescription = "Allowed" }) {
            drawCircle(palette.ink, 14 * density * on)
            tick(palette.over, on)
        } else BasicText("Allow", style = Body.copy(color = palette.ink, fontWeight = FontWeight.SemiBold))
    }
}
