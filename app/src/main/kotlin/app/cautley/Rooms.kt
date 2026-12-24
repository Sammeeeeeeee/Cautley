package app.cautley

import android.content.Intent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.launch

private val SAID = mapOf(ONE to "Single colour", REAL to "Original", OWN to "Its own colour", TILE to "Soft tile")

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
    Either("Home screen", "List", list, palette, Modifier.padding(horizontal = MARGIN.dp, vertical = 8.dp)) { list = it }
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
                        scope.launch { apps.draw() }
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
        item { Line("Get an icon pack", "", palette) { context.go(Intent(Intent.ACTION_VIEW, "market://search?q=icon pack&c=apps".toUri())) } }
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
fun WidgetRoom(widgets: Widgets, choices: Choices, grants: Grants, palette: Palette, back: () -> Unit, add: () -> Unit) = Hall("Widgets", palette, back) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ending()) {
        item("music") {
            Switch("Music opens itself", choices.music, grants.notices, palette, Modifier.animateItem().padding(bottom = 12.dp).fillMaxWidth(), DrawScope::bars) { choices.music = it }
        }
        items(choices.widgets.keys.toList(), key = { it }) { id ->
            val name = remember(id) { widgets.info(id)?.let(widgets::label) ?: "Widget" }
            Row(Modifier.animateItem().fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText(name, Modifier.weight(1f), Body.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = 1)
                Canvas(Modifier.offset(x = 14.dp).size(48.dp).semantics { contentDescription = "Remove $name" }.clickable(null, null) { widgets.remove(id) }) { cross(palette.quiet) }
            }
        }
        item("add") { BasicText("Add a widget", Modifier.animateItem().fillMaxWidth().clickable(null, null, role = Role.Button, onClick = add).padding(vertical = 18.dp), Body.copy(color = palette.ink, fontWeight = FontWeight.SemiBold)) }
    }
}

@Composable
fun HiddenRoom(apps: Apps, palette: Palette, back: () -> Unit, open: (App) -> Unit) = Hall("Hidden apps", palette, back) {
    val scope = rememberCoroutineScope()
    if (apps.hidden.isEmpty()) return@Hall BasicText("None. To hide an app, hold it and choose Hide.", Modifier.padding(horizontal = MARGIN.dp, vertical = 8.dp), Body.copy(color = palette.quiet))
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ending()) {
        items(apps.hidden, key = { it.id }) { app ->
            Row(Modifier.animateItem().fillMaxWidth().height(68.dp).clickable(null, null) { open(app) }, verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(ICON.dp)) { app.list?.draw(this, center.x, center.y, size.width, palette) }
                BasicText(app.name, Modifier.weight(1f).padding(start = GAP.dp), Body.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = 1)
                Canvas(
                    Modifier.offset(x = 13.dp).size(48.dp).semantics { contentDescription = "Show ${app.name} again" }
                        .clickable(null, null) { scope.launch { apps.hide(app, false) } }.padding(13.dp),
                ) { eye(palette.text, shut = true) }
            }
        }
    }
}

/** What Android lets Cautley do, and what for. */
@Composable
fun AccessRoom(grants: Grants, palette: Palette, back: () -> Unit) = Hall("Permissions", palette, back) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ending()) {
        items(grants.all, key = { it.name }) { grant ->
            val on by animateFloatAsState(if (grant.given) 1f else 0f, spring(1f, 500f))
            Row(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.clickable(null, null, role = Role.Button, onClick = grant.ask).padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                    BasicText(grant.name, style = Body.copy(color = palette.text))
                    BasicText(grant.why, style = Label.copy(color = palette.quiet))
                }
                if (grant.given) Canvas(Modifier.size(28.dp).semantics { contentDescription = "Allowed" }) {
                    drawCircle(palette.ink, 14 * density * on)
                    tick(palette.over, on)
                } else BasicText("Allow", style = Body.copy(color = palette.ink, fontWeight = FontWeight.SemiBold))
            }
        }
        item { BasicText("Cautley has no internet permission.", Modifier.padding(vertical = 16.dp), Body.copy(color = palette.text)) }
    }
}
