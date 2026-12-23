package app.cautley

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Hung(val icon: Chosen) {
    val name = icon.picture.lowercase().replace('_', ' ').trim()
    val words = name.split(' ')
}

/** Another icon for one app, from any pack on the phone. The likeliest come first. */
@Composable
fun Wardrobe(app: App, apps: Apps, choices: Choices, palette: Palette, done: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val query = rememberTextFieldState()
    val all by produceState<List<Hung>?>(null) { value = withContext(Dispatchers.Default) { apps.pictures().map(::Hung) } }
    val typed = query.text.toString()
    val shown by produceState<List<Chosen>?>(null, all, typed) { value = all?.let { withContext(Dispatchers.Default) { it.like(typed, app) } } }
    val worn = choices.icons[app.id]
    fun wear(icon: Chosen?) {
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
        if (shown?.isEmpty() == true) return@Column Empty(palette)
        LazyVerticalGrid(
            GridCells.Fixed(5), Modifier.fillMaxSize().navigationBarsPadding(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) {
            if (typed.isBlank() && worn != null) item("own") {
                val own by produceState<Art?>(null) { value = apps.sample(app, REAL) }
                Hanger("Its own icon", false, palette, { wear(null) }) { own?.draw(this, center.x, center.y, 48 * density, palette) }
            }
            items(shown.orEmpty(), key = { "${it.pack}/${it.picture}" }) { icon ->
                val image by produceState<ImageBitmap?>(null, icon) { value = apps.picture(icon) }
                Hanger(icon.picture.replace('_', ' '), icon == worn, palette, { wear(icon) }) {
                    image?.let { cover(it, Size(48 * density, 48 * density), Offset(center.x - 24 * density, center.y - 24 * density)) }
                }
            }
        }
    }
}

@Composable
private fun Hanger(name: String, on: Boolean, palette: Palette, wear: () -> Unit, draw: DrawScope.() -> Unit) = Canvas(
    Modifier.fillMaxWidth().height(68.dp).semantics { contentDescription = name }.clickable(null, null, onClick = wear),
) {
    val side = 62 * density
    if (on) drawRoundRect(palette.ink.copy(alpha = .2f), Offset(center.x - side / 2, center.y - side / 2), Size(side, side), CornerRadius(side * .31f))
    draw()
}

/** Those called like what was typed, or with nothing typed, like the app itself and then the rest. */
private fun List<Hung>.like(typed: String, app: App): List<Chosen> {
    fun by(how: (Hung) -> Float?) = mapNotNull { hung -> how(hung)?.let { hung.icon to it } }.sortedBy { it.second }.map { it.first }
    fun called(name: String) = by { sure(it.name, it.words, name) }
    val query = plain(typed)
    if (query.isNotEmpty()) return called(query).ifEmpty { by { guess(it.name, it.words, query) } }
    return (called(app.key) + app.words.filter { it.length > 2 }.flatMap(::called) + map(Hung::icon)).distinct()
}
