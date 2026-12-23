package app.cautley

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

private class Hung(val icon: Chosen) {
    val name = icon.picture.lowercase().replace('_', ' ').trim()
    val words = name.split(' ')
}

/** One pack: all it has, or what fits. */
private class Rack<T>(val pack: String, val name: String, val icons: List<T>)

/** Another icon for one app, from any pack on the phone, or only from one. The likeliest come first. */
@Composable
fun Wardrobe(app: App, apps: Apps, choices: Choices, palette: Palette, done: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val feel = LocalFeel.current
    val query = rememberTextFieldState()
    var only by remember { mutableStateOf<String?>(null) }
    val all by produceState<List<Rack<Hung>>?>(null) {
        value = withContext(Dispatchers.Default) {
            apps.pictures().groupBy(Chosen::pack).map { (pack, icons) -> Rack(pack, Pack.label(context, pack), icons.map(::Hung)) }
        }
    }
    val typed = query.text.toString()
    val shown by produceState<List<Rack<Chosen>>?>(null, all, typed, only) {
        value = withContext(Dispatchers.Default) {
            val racks = all?.filter { only == null || it.pack == only } ?: return@withContext null
            fun fit(how: (List<Hung>) -> List<Chosen>) = racks.map { ensureActive(); Rack(it.pack, it.name, how(it.icons)) }.filter { it.icons.isNotEmpty() }
            fit { it.like(typed, app) }.ifEmpty { fit { it.near(typed) } }
        }
    }
    val grid = rememberLazyGridState()
    LaunchedEffect(typed, only) { grid.scrollToItem(0) }
    fun look(pack: String?) {
        feel.press()
        only = pack
    }
    val worn = choices.icons[app.id]
    fun wear(icon: Chosen?) {
        feel.land()
        scope.launch { apps.dress(app, icon) }
        done()
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        Seek("Search icons", query, palette) { app.list?.draw(this, center.x, center.y, size.width, palette) }
        if (all?.isEmpty() == true) return@Column BasicText(
            "Get an icon pack",
            Modifier.fillMaxWidth().clickable(null, null) { context.go(Intent(Intent.ACTION_VIEW, "market://search?q=icon pack&c=apps".toUri())) }
                .padding(horizontal = MARGIN.dp, vertical = 20.dp),
            Body.copy(color = palette.ink),
        )
        if (all.orEmpty().size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = MARGIN.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
            Chip("All", only == null, palette) { look(null) }
            all.orEmpty().forEach { Chip(it.name, only == it.pack, palette) { look(it.pack) } }
        }
        if (shown?.isEmpty() == true) return@Column Empty(palette)
        LazyVerticalGrid(
            GridCells.Fixed(5), Modifier.fillMaxSize().navigationBarsPadding(), grid,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (typed.isBlank() && worn != null) item("own") {
                val own by produceState<Art?>(null) { value = apps.sample(app, REAL) }
                Hanger("Its own icon", false, palette, { wear(null) }) { own?.draw(this, center.x, center.y, 48 * density, palette) }
            }
            shown.orEmpty().forEach { rack ->
                val some = shown.orEmpty().size > 1
                item(rack.pack, { GridItemSpan(maxLineSpan) }) {
                    val sign by produceState<Art?>(null) { value = apps.sample(app, rack.pack) }
                    Row(
                        Modifier.fillMaxWidth().height(56.dp).clickable(null, null, enabled = some) { look(rack.pack) }.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Canvas(Modifier.size(32.dp)) { sign?.draw(this, center.x, center.y, size.width, palette) }
                        BasicText(
                            rack.name, Modifier.weight(1f).padding(horizontal = 12.dp), Body.copy(color = palette.text, fontWeight = FontWeight.SemiBold),
                            overflow = TextOverflow.Ellipsis, maxLines = 1,
                        )
                        BasicText(NumberFormat.getInstance().format(rack.icons.size), style = Label.copy(color = palette.quiet))
                    }
                }
                // Side by side, each pack shows its best. On its own, everything.
                items(if (some) rack.icons.take(15) else rack.icons, key = { "${it.pack}/${it.picture}" }) { icon ->
                    val image by produceState<Art?>(null, icon) { value = apps.picture(icon) }
                    Hanger(icon.picture.replace('_', ' '), icon == worn, palette, { wear(icon) }) {
                        image?.draw(this, center.x, center.y, 48 * density, palette)
                    }
                }
            }
        }
    }
}

@Composable
private fun Chip(name: String, on: Boolean, palette: Palette, choose: () -> Unit) = Box(
    Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(if (on) palette.ink.copy(alpha = .2f) else palette.text.copy(alpha = .06f))
        .semantics { selected = on }.clickable(null, null, onClick = choose).padding(horizontal = 16.dp),
    Alignment.Center,
) { BasicText(name, style = Label.copy(color = palette.text), maxLines = 1) }

@Composable
private fun Hanger(name: String, on: Boolean, palette: Palette, wear: () -> Unit, draw: DrawScope.() -> Unit) = Canvas(
    Modifier.fillMaxWidth().height(68.dp).semantics { contentDescription = name }.clickable(null, null, onClick = wear),
) {
    val side = 62 * density
    if (on) drawRoundRect(palette.ink.copy(alpha = .2f), Offset(center.x - side / 2, center.y - side / 2), Size(side, side), CornerRadius(side * .31f))
    draw()
}

private fun List<Hung>.by(how: (Hung) -> Float?) = mapNotNull { hung -> how(hung)?.let { hung.icon to it } }.sortedBy { it.second }.map { it.first }

/** With a mistake in it, what was typed may still be close to something. */
private fun List<Hung>.near(typed: String) = plain(typed).let { query -> by { guess(it.name, it.words, query) } }

/** Those called like what was typed, or with nothing typed, like the app itself and then the rest. */
private fun List<Hung>.like(typed: String, app: App): List<Chosen> {
    fun called(name: String) = by { sure(it.name, it.words, name) }
    val query = plain(typed)
    if (query.isNotEmpty()) return called(query)
    return (called(app.key) + app.words.filter { it.length > 2 }.flatMap(::called) + map(Hung::icon)).distinct()
}
