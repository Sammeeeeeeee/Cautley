package app.cautley

import android.Manifest
import android.content.Intent
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** What the page is open at: everything, or only an icon for one app, or only widgets. */
class Page(val app: App? = null, val widgets: Boolean = false)

/** Everything there is to choose, on one page that slides over the home screen. */
@Composable
fun Settings(
    apps: Apps, choices: Choices, pictures: Pictures, music: Music, widgets: Widgets,
    visits: Int, page: Page, stage: Stage, palette: Palette, open: (App) -> Unit,
) {
    val motion = stage.motion
    val shown by remember { derivedStateOf { motion.settingsOpen || motion.settings >= .001f } }
    if (!shown) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }
    var dark by remember { mutableStateOf(false) }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { pictures.choose(uri, dark, stage.size.width.toInt(), stage.size.height.toInt()) }
    }
    val calendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        choices.events = it
        if (!it) context.go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
    }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = (1 - motion.settings) * size.height
                shape = RoundedCornerShape((44 * (1 - motion.settings)).coerceAtLeast(0f).dp)
                clip = true
            }
            .background(palette.ground)
            .clickable(null, null) {},
    ) {
        if (page.app != null) return@Box Wardrobe(page.app, apps, choices, palette) { motion.moveSettings(false) }
        if (picking) androidx.activity.compose.BackHandler { picking = false }
        if (picking || page.widgets) return@Box Shelves(widgets, apps, palette)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding()
                .padding(start = MARGIN.dp, end = MARGIN.dp, top = 40.dp, bottom = MARGIN.dp),
        ) {
            BasicText("Cautley", style = Title.copy(color = palette.text))
            Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
                val ratio = (stage.size.width / stage.size.height).coerceIn(.4f, .8f) * 1.32f
                for (night in listOf(false, true)) Wallpaper(
                    pictures.of(night), night, night && pictures.night != null, palette,
                    Modifier.weight(1f).aspectRatio(ratio),
                    choose = {
                        dark = night
                        photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    remove = { pictures.remove(night) },
                )
            }
            // Only a wallpaper set in Android needs this. One chosen here is ours to read.
            if (pictures.of(isSystemInDarkTheme())?.let { it.sharp == null || pictures.day == null } == true) Toggle("Glass bends the wallpaper", pictures.readable, palette) {
                val all = Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION
                if (!context.go(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:${context.packageName}".toUri()))) context.go(Intent(all))
            }
            val packs = remember(visits) { Pack.installed(context) }
            val sample = apps.dock.firstOrNull()
            Styles("Home icons", packs, choices.homeIcons, sample, apps, palette) {
                choices.homeIcons = it
                scope.launch { apps.draw() }
            }
            Styles("List icons", packs, choices.listIcons, sample, apps, palette) {
                choices.listIcons = it
                scope.launch { apps.draw() }
            }
            var listed by remember { mutableStateOf(false) }
            Column(Modifier.padding(top = 16.dp).animateContentSize(spring(.8f, 500f))) {
                Line("Widgets", palette, Modifier.clickable(null, null) { if (choices.widgets.isEmpty()) picking = true else listed = !listed }) {
                    BasicText("${choices.widgets.size + 1}", style = Body.copy(color = palette.quiet))
                }
                if (listed) {
                    choices.widgets.forEach { (id, tall) ->
                        Line(widgets.info(id)?.let(widgets::label) ?: "Widget", palette, Modifier.padding(start = GAP.dp)) {
                            for (size in Widgets.SIZES) Canvas(
                                Modifier.size(34.dp, 44.dp).semantics { contentDescription = "$size high"; selected = size == tall }
                                    .clickable(null, null) { widgets.resize(id, size) },
                            ) {
                                val high = (6 + size / 14f) * density
                                drawRoundRect(
                                    if (size == tall) palette.ink else palette.faint,
                                    Offset(center.x - 10 * density, center.y - high / 2), Size(20 * density, high), CornerRadius(3.5f * density),
                                )
                            }
                            Canvas(
                                Modifier.offset(x = 14.dp).size(44.dp).semantics { contentDescription = "Remove" }.clickable(null, null) { widgets.remove(id) },
                            ) { cross(palette.text) }
                        }
                    }
                    Line("Add a widget", palette, Modifier.padding(start = GAP.dp).clickable(null, null) { picking = true }) {}
                }
            }
            var unseen by remember { mutableStateOf(false) }
            if (apps.hidden.isNotEmpty()) Column(Modifier.animateContentSize(spring(.8f, 500f))) {
                Line("Hidden apps", palette, Modifier.clickable(null, null) { unseen = !unseen }) {
                    BasicText("${apps.hidden.size}", style = Body.copy(color = palette.quiet))
                }
                if (unseen) apps.hidden.forEach { app ->
                    Row(Modifier.fillMaxWidth().height(60.dp).clickable(null, null) { open(app) }, verticalAlignment = Alignment.CenterVertically) {
                        Canvas(Modifier.size(40.dp)) { app.list?.draw(this, center.x, center.y, size.width, palette) }
                        BasicText(app.name, Modifier.weight(1f).padding(start = GAP.dp), Body.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = 1)
                        Canvas(
                            Modifier.offset(x = 13.dp).size(48.dp).semantics { contentDescription = "Show ${app.name} again" }
                                .clickable(null, null) { scope.launch { apps.hide(app, false) } }.padding(13.dp),
                        ) { eye(palette.text, shut = false) }
                    }
                }
            }
            val mayRead = remember(visits, choices.events) { context.may(Manifest.permission.READ_CALENDAR) }
            Spacer(Modifier.height(16.dp))
            Toggle("Next events", choices.events && mayRead, palette) {
                if (mayRead) choices.events = it else calendar.launch(Manifest.permission.READ_CALENDAR)
            }
            Toggle("Next alarm", choices.alarm, palette) { choices.alarm = it }
            Toggle("Notification counts", choices.counts && music.allowed, palette) {
                if (music.allowed) choices.counts = it else {
                    choices.counts = true
                    context.askForNotices()
                }
            }
            Toggle("Music opens itself", choices.music && music.allowed, palette) {
                if (music.allowed) choices.music = it else {
                    choices.music = true
                    context.askForNotices()
                }
            }
            Toggle("Double tap to lock", choices.lock && Lock.allowed, palette) {
                if (Lock.allowed) choices.lock = it else {
                    choices.lock = true
                    context.go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
            }
        }
    }
}

@Composable
private fun Line(name: String, palette: Palette, modifier: Modifier = Modifier, end: @Composable () -> Unit) = Row(
    modifier.fillMaxWidth().height(60.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    BasicText(name, Modifier.weight(1f).padding(end = 12.dp), Body.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = 1)
    end()
}

@Composable
private fun Wallpaper(
    picture: Picture?, night: Boolean, own: Boolean, palette: Palette, modifier: Modifier, choose: () -> Unit, remove: () -> Unit,
) = Box(
    modifier
        .clip(RoundedCornerShape(28.dp))
        .semantics { contentDescription = if (night) "Wallpaper in dark mode" else "Wallpaper" }
        .clickable(null, null, onClick = choose),
) {
    Canvas(Modifier.fillMaxSize()) {
        val sharp = picture?.sharp
        val plain = if (picture?.dark ?: night) Color(0xFF17171B) else Color(0xFFDFE1EA)
        if (sharp != null) cover(sharp, size) else drawRect(if (picture == null) plain else lerp(plain, picture.accent, .35f))
        val sign = if (picture?.dark ?: night) Color.White else Color(0xFF17171B)
        val at = Offset(24 * density, size.height - 24 * density)
        // On a photo it needs a disc of its own.
        if (sharp != null) drawCircle(palette.ground, 13 * density, at)
        val shown = if (sharp != null) palette.text else sign
        if (night) moon(at, 8 * density, shown) else sun(at, 8 * density, shown)
        if (picture == null) {
            val arm = 9 * density
            drawLine(sign, center - Offset(arm, 0f), center + Offset(arm, 0f), 2 * density, StrokeCap.Round)
            drawLine(sign, center - Offset(0f, arm), center + Offset(0f, arm), 2 * density, StrokeCap.Round)
        }
    }
    if (own) Canvas(
        Modifier.align(Alignment.TopEnd).size(48.dp).semantics { contentDescription = "Remove wallpaper" }.clickable(null, null, onClick = remove),
    ) {
        drawCircle(palette.ground, 13 * density)
        cross(palette.text, .1f)
    }
}

@Composable
private fun Styles(
    name: String, packs: List<String>, chosen: String, sample: App?, apps: Apps, palette: Palette, choose: (String) -> Unit,
) = Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically) {
    BasicText(name, Modifier.padding(end = 16.dp), Body.copy(color = palette.text))
    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), Arrangement.End) {
        for (style in STYLES + packs) {
            val art by produceState<Art?>(null, sample, style) { value = sample?.let { apps.sample(it, style) } }
            val on by animateFloatAsState(if (style == chosen) 1f else 0f, spring(.6f, 600f))
            Canvas(
                Modifier.size(52.dp)
                    .semantics { contentDescription = SAID[style] ?: style; selected = style == chosen }
                    .clickable(null, null, role = Role.RadioButton) { choose(style) },
            ) {
                if (on > .01f) {
                    val side = size.width * (.7f + .3f * on)
                    drawRoundRect(
                        lerp(palette.ground, palette.ink, .2f * on.coerceIn(0f, 1f)),
                        Offset((size.width - side) / 2, (size.height - side) / 2), Size(side, side), CornerRadius(side * .31f),
                    )
                }
                art?.draw(this, center.x, center.y, 34 * density, palette)
            }
        }
    }
}

private val SAID = mapOf(ONE to "Single colour", REAL to "Original", OWN to "Its own colour", TILE to "Soft tile")

@Composable
private fun Toggle(name: String, on: Boolean, palette: Palette, change: (Boolean) -> Unit) {
    val view = LocalView.current
    val at by animateFloatAsState(if (on) 1f else 0f, spring(.62f, 520f))
    Line(name, palette, Modifier.semantics { selected = on }.clickable(null, null, role = Role.Switch) {
        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        change(!on)
    }) {
        Canvas(Modifier.size(50.dp, 30.dp)) {
            val off = lerp(palette.ground, palette.text, .2f)
            drawRoundRect(lerp(off, palette.ink, at.coerceIn(0f, 1f)), cornerRadius = CornerRadius(size.height))
            // It stretches on the way across.
            val stretch = 4 * at * (1 - at) * 7 * density
            val r = 11 * density
            val x = lerp(15 * density, size.width - 15 * density, at)
            drawRoundRect(
                Color.White, Offset(x - r - stretch / 2, size.height / 2 - r), Size(2 * r + stretch, 2 * r), CornerRadius(r),
            )
        }
    }
}

private fun DrawScope.cross(colour: Color, reach: Float = .13f) {
    val r = size.width * reach
    drawLine(colour, center + Offset(-r, -r), center + Offset(r, r), 2 * density, StrokeCap.Round)
    drawLine(colour, center + Offset(-r, r), center + Offset(r, -r), 2 * density, StrokeCap.Round)
}

private fun DrawScope.sun(at: Offset, r: Float, colour: Color) {
    drawCircle(colour, r * .5f, at)
    for (i in 0 until 8) {
        val way = (i * PI / 4).let { Offset(cos(it).toFloat(), sin(it).toFloat()) }
        drawLine(colour, at + way * (r * .8f), at + way * (r * 1.05f), r * .2f, StrokeCap.Round)
    }
}

private fun DrawScope.moon(at: Offset, r: Float, colour: Color) = drawPath(
    Path.combine(
        androidx.compose.ui.graphics.PathOperation.Difference,
        Path().apply { addOval(androidx.compose.ui.geometry.Rect(at, r)) },
        Path().apply { addOval(androidx.compose.ui.geometry.Rect(at + Offset(r * .62f, -r * .42f), r * .86f)) },
    ),
    colour,
)
