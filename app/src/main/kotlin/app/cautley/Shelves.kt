package app.cautley

import android.appwidget.AppWidgetProviderInfo
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

private const val TALL = 148f

private class Shelf(val name: String, val art: () -> Art?, val widgets: List<Kind>) {
    val key = plain(name)
    val words = words(name)
}

private class Kind(val name: String, val info: AppWidgetProviderInfo) {
    val key = plain(name)
    val words = words(name)
}

/** Every widget on the phone: a shelf for each app, and each one shown as it would look here. */
@Composable
fun Shelves(widgets: Widgets, apps: Apps, palette: Palette) {
    val context = LocalContext.current
    val query = rememberTextFieldState()
    val asked = Widgets.asked
    val all by produceState<List<Shelf>?>(null, apps.all, asked) {
        value = withContext(Dispatchers.Default) {
            val known = apps.all.associateBy(App::packageName)
            widgets.available().groupBy { it.provider.packageName }.map { (from, infos) ->
                val name = known[from]?.name ?: runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(from, 0)).toString() } }.getOrDefault(from)
                Shelf(name, { known[from]?.list }, infos.map { Kind(widgets.label(it), it) }.sortedBy(Kind::name))
            }.sortedBy(Shelf::key)
        }
    }
    val typed = plain(query.text.toString())
    val shown = remember(all, typed) {
        val shelves = all.orEmpty()
        if (typed.isEmpty()) return@remember shelves
        val found = shelves.mapNotNull { shelf ->
            val whole = match(shelf.key, shelf.words, typed)
            if (whole != null && whole < SURE) return@mapNotNull whole to shelf
            val some = shelf.widgets.filter { sure(it.key, it.words, typed) != null }
            if (some.isNotEmpty()) 1f to Shelf(shelf.name, shelf.art, some) else whole?.let { it to shelf }
        }.sortedBy { it.first }
        found.filter { it.first < SURE || found[0].first >= SURE }.map { it.second }
    }
    val list = rememberLazyListState()
    LaunchedEffect(typed) { list.scrollToItem(0) }
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        if (asked != null) Box(Modifier.padding(top = 16.dp).height(68.dp).padding(horizontal = MARGIN.dp), Alignment.CenterStart) {
            BasicText("Tap to add", style = Body.copy(color = palette.quiet))
        } else Seek("Search widgets", query, palette) { magnifier(center.x, center.y, 26 * density, palette.text) }
        if (all != null && shown.isEmpty()) return@Column Empty(palette)
        LazyColumn(
            Modifier.fillMaxSize(), list,
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
        ) {
            items(shown, key = { it.name + it.widgets.first().info.provider }) { shelf ->
                Column(Modifier.animateItem().padding(bottom = 28.dp)) {
                    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = MARGIN.dp), verticalAlignment = Alignment.CenterVertically) {
                        Canvas(Modifier.size(32.dp)) { shelf.art()?.draw(this, center.x, center.y, size.width, palette) }
                        BasicText(
                            shelf.name, Modifier.padding(start = 12.dp), Body.copy(color = palette.text, fontWeight = FontWeight.SemiBold),
                            overflow = TextOverflow.Ellipsis, maxLines = 1,
                        )
                    }
                    LazyRow(contentPadding = PaddingValues(horizontal = MARGIN.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(shelf.widgets, key = { it.info.provider.flattenToString() + it.name }) { Sample(it.name, it.info, shelf, widgets, palette) }
                    }
                }
            }
        }
    }
}

@Composable
fun Empty(palette: Palette) = BasicText("Nothing found", Modifier.padding(horizontal = MARGIN.dp, vertical = 20.dp), Body.copy(color = palette.quiet))

/** A page's own search, laid out like a row of the list. */
@Composable
fun Seek(hint: String, query: TextFieldState, palette: Palette, sign: DrawScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().padding(top = 16.dp).height(68.dp).padding(horizontal = MARGIN.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Canvas(Modifier.size(ICON.dp), onDraw = sign)
    Box(Modifier.weight(1f).padding(start = GAP.dp), Alignment.CenterStart) {
        if (query.text.isEmpty()) BasicText(hint, style = Body.copy(color = palette.quiet))
        BasicTextField(
            query, Modifier.fillMaxWidth().semantics { contentDescription = hint },
            textStyle = Body.copy(color = palette.text), lineLimits = TextFieldLineLimits.SingleLine, cursorBrush = SolidColor(palette.ink),
        )
    }
}

/** How light a picture is that lets most of what is behind it through, or null if it does not. */
private fun ImageBitmap.bare(): Float? = runCatching {
    val small = asAndroidBitmap().scale(24, 24)
    val seen = (0 until 24 * 24).map { small.getColor(it % 24, it / 24) }
    val solid = seen.sumOf { it.alpha().toDouble() }
    if (solid > seen.size * .6) null else (seen.sumOf { (it.luminance() * it.alpha()).toDouble() } / solid.coerceAtLeast(.001)).toFloat()
}.getOrNull()

@Composable
private fun Sample(name: String, info: AppWidgetProviderInfo, shelf: Shelf, widgets: Widgets, palette: Palette) {
    val view = LocalView.current
    val density = view.resources.displayMetrics.density
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .95f else 1f, spring(.5f, 700f))
    val natural = remember(info) { widgets.natural(info) }
    val live = remember(info, palette) { widgets.preview(info, palette) }
    val image by produceState<Pair<ImageBitmap, Float?>?>(null, info) {
        if (live == null) value = withContext(Dispatchers.IO) { widgets.image(info)?.let { it to it.bare() } }
    }
    val picture = image?.first
    // One made to stand on a wallpaper is as pale as this page, or as dark.
    val lost = image?.second?.let { it > .5f != palette.dark } == true
    val shape = if (live == null && picture != null) Size(picture.width.toFloat(), picture.height.toFloat()) else natural
    val inner = TALL - 24
    val wide = (inner * shape.width / shape.height + 24).coerceIn(TALL, 300f)
    Column(
        Modifier.width(wide.dp).graphicsLayer { scaleX = scale; scaleY = scale }.semantics { contentDescription = "$name, ${shelf.name}" }
            .clickable(source, null) {
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                widgets.add(info)
            },
    ) {
        Box(Modifier.fillMaxWidth().height(TALL.dp).clip(RoundedCornerShape(28.dp)).background(if (lost) palette.text.copy(alpha = .86f) else palette.text.copy(alpha = .06f)), Alignment.Center) {
            if (live != null) {
                val fit = min((wide - 24) / natural.width, inner / natural.height)
                AndroidView(
                    { live() },
                    Modifier.requiredSize(natural.width.dp, natural.height.dp).graphicsLayer { scaleX = fit; scaleY = fit }.clip(RoundedCornerShape((16 / fit).dp)),
                )
                // The preview is only to look at.
                Box(Modifier.fillMaxSize().clickable(source, null) { view.performHapticFeedback(HapticFeedbackConstants.CONFIRM); widgets.add(info) })
            } else Canvas(Modifier.fillMaxSize().padding(12.dp)) {
                if (picture == null) return@Canvas shelf.art()?.draw(this, center.x, center.y, 56 * density, palette) ?: Unit
                val fit = min(size.width / picture.width, size.height / picture.height)
                val area = Size(picture.width * fit, picture.height * fit)
                val at = Rect(center - Offset(area.width, area.height) / 2f, area)
                clipPath(Path().apply { addRoundRect(RoundRect(at, CornerRadius(14 * density))) }) { cover(picture, area, at.topLeft) }
            }
        }
        BasicText(name, Modifier.padding(start = 4.dp, top = 10.dp), Label.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = 1)
        BasicText(widgets.cells(info).let { (x, y) -> "$x × $y" }, Modifier.padding(start = 4.dp), Label.copy(color = palette.quiet), maxLines = 1)
    }
}
