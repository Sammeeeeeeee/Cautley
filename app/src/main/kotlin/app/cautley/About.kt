package app.cautley

import android.content.Intent
import android.os.Build
import androidx.annotation.FontRes
import androidx.annotation.RawRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val HOME = "https://github.com/Sammeeeeeeee/Cautley"

@Composable
fun AboutRoom(palette: Palette, back: () -> Unit, enter: (Room) -> Unit) = Hall("About", palette, back) {
    val context = LocalContext.current
    val version = version()
    fun visit(page: String) = context.go(Intent(Intent.ACTION_VIEW, "$HOME/$page".toUri()))
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ending())) {
        Row(Modifier.padding(top = 4.dp, bottom = 20.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            Mark()
            Column {
                BasicText("Cautley", style = Title.copy(color = palette.text))
                BasicText(version, style = Body.copy(color = palette.quiet))
            }
        }
        Line("What's new", "", palette) { visit("releases/tag/v$version") }
        Line("Report a problem", "", palette) {
            visit("issues/new?body=" + android.net.Uri.encode("\n\nCautley $version, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}"))
        }
        Line("Source code", "", palette) { visit("") }
        Line("Open source", "", palette) { enter(Room.Source) }
        Line("Wallpapers", "", palette) { enter(Room.Credits) }
    }
}

/** The app's own sign, which writes itself. A tap sends it round. */
@Composable
private fun Mark() {
    val feel = LocalFeel.current
    val scope = rememberCoroutineScope()
    val cobalt = colorResource(R.color.cobalt)
    val written = remember { Animatable(0f) }
    val turn = remember { Animatable(0f) }
    LaunchedEffect(Unit) { written.animateTo(1f, tween(800, 120)) }
    Canvas(
        Modifier.size(88.dp).graphicsLayer { rotationZ = turn.value }.clickable(null, null) {
            feel.lift()
            scope.launch { turn.animateTo(turn.targetValue + 360, spring(.5f, 90f)) }
        },
    ) {
        drawRoundRect(cobalt, cornerRadius = CornerRadius(size.width * .31f))
        val unit = size.width / 72
        val r = 18.5f * unit
        // The gap is where the dot goes.
        val at = center - Offset(1.6f * unit, 0f)
        drawArc(Color.White, -43f, -274f * smooth(0f, .85f, written.value), false, at - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(11 * unit, cap = StrokeCap.Round))
        drawCircle(Color.White, 6 * unit * smooth(.75f, 1f, written.value), at + Offset(18.7f * unit, 0f))
    }
}

/** Something somebody else made that Cautley is made with. */
class Work(val name: String, val by: String, val terms: Terms, val link: String, @FontRes val font: Int = 0, val weight: Int? = null)

/** A licence is there to read in full. Without one it has to be said. */
enum class Terms(val says: String = "", @RawRes val text: Int = 0) {
    Apache(text = R.raw.apache), Ofl(text = R.raw.ofl), Free("Public domain"), Google("Not open source"),
}

/** The names and years are those written in the fonts themselves. */
private val FONTS = listOf(
    Work("Geist", "2024 The Geist Project Authors", Terms.Ofl, "https://github.com/vercel/geist-font", R.font.geist, 600),
    Work("Familjen Grotesk", "2021 The Familjen Grotesk Project Authors", Terms.Ofl, "https://github.com/Familjen-Sthlm/Familjen-Grotesk", R.font.familjen, 600),
    Work("Bricolage Grotesque", "2022 The Bricolage Grotesque Project Authors", Terms.Ofl, "https://github.com/ateliertriay/bricolage", R.font.bricolage),
    Work("Fraunces", "2020 The Fraunces Project Authors", Terms.Ofl, "https://github.com/undercasetype/Fraunces", R.font.fraunces),
    Work("Unbounded", "2022 The Unbounded Project Authors", Terms.Ofl, "https://github.com/googlefonts/unbounded", R.font.unbounded),
    Work("Big Shoulders", "2019 The Big Shoulders Project Authors", Terms.Ofl, "https://github.com/xotypeco/big_shoulders", R.font.shoulders),
    Work("Doto", "2024 The Doto Project Authors", Terms.Ofl, "https://github.com/oliverlalan/Doto", R.font.doto),
    Work("Bagel Fat One", "2022 The Bagel Fat Project Authors", Terms.Ofl, "https://github.com/JAMO-TYPEFACE/BagelFat", R.font.bagel),
)

/** Everything in the release's runtime classpath. What only comes along with something else is under its maker. */
private val CODE = listOf(
    Work("Jetpack Compose and AndroidX", "The Android Open Source Project", Terms.Apache, "https://github.com/androidx/androidx"),
    Work("Kotlin", "JetBrains and contributors", Terms.Apache, "https://github.com/JetBrains/kotlin"),
    Work("Kotlin coroutines and serialization", "JetBrains and contributors", Terms.Apache, "https://github.com/Kotlin/kotlinx.coroutines"),
    Work("Firebase components and Data Transport", "Google", Terms.Apache, "https://github.com/firebase/firebase-android-sdk"),
    Work("Guava ListenableFuture", "The Guava Authors", Terms.Apache, "https://github.com/google/guava"),
    Work("JSpecify", "The JSpecify Authors", Terms.Apache, "https://github.com/jspecify/jspecify"),
    Work("javax.inject", "The JSR-330 Expert Group", Terms.Apache, "https://github.com/javax-inject/javax-inject"),
    Work("ML Kit and Google Play services", "Google", Terms.Google, "https://developers.google.com/ml-kit/terms"),
    Work("Time zone places", "The tz database", Terms.Free, "https://www.iana.org/time-zones"),
    Work("Sunrise and sunset", "NOAA", Terms.Free, "https://gml.noaa.gov/grad/solcalc/"),
)

@Composable
fun SourceRoom(palette: Palette, back: () -> Unit, read: (Work) -> Unit) = Hall("Open source", palette, back) {
    val context = LocalContext.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ending()) {
        items(FONTS + CODE, key = Work::name) { work ->
            Column(
                Modifier.fillMaxWidth().clickable(null, null, role = Role.Button) {
                    if (work.terms.text != 0) read(work) else context.go(Intent(Intent.ACTION_VIEW, work.link.toUri()))
                }.padding(vertical = 11.dp),
            ) {
                // A typeface is its own best sample.
                val style = remember(work) { if (work.font == 0) Body else Title.copy(fontFamily = work.face(), fontWeight = FontWeight.Normal, letterSpacing = Body.letterSpacing) }
                BasicText(work.name, style = style.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = if (work.font == 0) 2 else 1)
                if (work.terms.says.isNotEmpty()) BasicText(work.terms.says, Modifier.padding(top = 2.dp), Label.copy(color = palette.quiet))
            }
        }
    }
}

private fun Work.face() = FontFamily(if (weight == null) Font(font) else Font(font, variationSettings = FontVariation.Settings(FontVariation.weight(weight))))

/** The licence word for word, as both of them ask. */
@Composable
fun LicenceRoom(work: Work, palette: Palette, back: () -> Unit) = Hall(work.name, palette, back) {
    val context = LocalContext.current
    val text by produceState(emptyList<String>(), work) {
        value = withContext(Dispatchers.IO) { context.resources.openRawResource(work.terms.text).bufferedReader().use { paragraphs(it.readText()) } }
    }
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = ending(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                BasicText(work.link.removePrefix("https://"), Modifier.clickable(null, null, role = Role.Button) { context.go(Intent(Intent.ACTION_VIEW, work.link.toUri())) }.padding(bottom = 8.dp), Label.copy(color = palette.ink, fontWeight = FontWeight.SemiBold))
            }
            item { BasicText(if (work.font == 0) work.by else "Copyright ${work.by} (${work.link})", style = Label.copy(color = palette.text)) }
            items(text) { BasicText(it, style = Label.copy(color = palette.text)) }
        }
    }
}

/** The lines of a licence are cut for paper. On a phone each paragraph finds its own. */
fun paragraphs(text: String) = text.split(Regex("\n\\s*\n"))
    .map { part -> part.lines().map(String::trim).filterNot { it.all('-'::equals) }.joinToString(" ") }
    .filter(String::isNotEmpty)

/** Where each wallpaper that is not drawn here was found. */
val FOUND = mapOf(
    Wall.Hatteras to "www.loc.gov/item/2011632977/", Wall.Saguaro to "www.loc.gov/item/2010630431/", Wall.Liberty to "www.loc.gov/item/2011632115/",
    Wall.Longhorn to "www.loc.gov/item/2011630854/", Wall.Sierra to "www.loc.gov/item/2013633686/", Wall.Dune to "www.loc.gov/item/2013631229/",
    Wall.Redwoods to "www.loc.gov/item/2013632688/", Wall.Neon to "www.loc.gov/item/2017881796/",
    Wall.Moon to "images.nasa.gov/details/GRC-2024-C-10114", Wall.Bobcat to "images.nasa.gov/details/AFRC2021-0029-10",
    Wall.Aurora to "images.nasa.gov/details/iss072e159172", Wall.Cities to "images.nasa.gov/details/iss072e189824",
    Wall.Desert to "images.nasa.gov/details/iss074e0320309", Wall.Andromeda to "images.nasa.gov/details/PIA15416",
    Wall.Nebula to "images.nasa.gov/details/PIA03515",
    Wall.Horse to "clevelandart.org/art/1955.295", Wall.Head to "clevelandart.org/art/1924.125", Wall.Ibis to "clevelandart.org/art/1974.3",
    Wall.Fuji to "clevelandart.org/art/1930.189", Wall.Rain to "clevelandart.org/art/1921.318", Wall.Thief to "clevelandart.org/art/1937.696",
    Wall.Flowers to "clevelandart.org/art/1958.46", Wall.Plums to "clevelandart.org/art/1955.310",
)

@Composable
fun CreditRoom(palette: Palette, back: () -> Unit) = Hall("Wallpapers", palette, back) {
    val context = LocalContext.current
    val small by produceState<ImageBitmap?>(null) { value = withContext(Dispatchers.IO) { ImageBitmap.imageResource(context.resources, R.drawable.walls) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ending()) {
        items(Wall.entries.filter { it.photo != 0 }) { wall ->
            Row(
                Modifier.fillMaxWidth().clickable(null, null, role = Role.Button) { FOUND[wall]?.let { context.go(Intent(Intent.ACTION_VIEW, "https://$it".toUri())) } }.padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(56.dp)) {
                    val image = small ?: return@Canvas
                    clipPath(Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(size.width * .31f))) }) {
                        drawImage(
                            image, IntOffset(wall.ordinal * image.height, 0), IntSize(image.height, image.height),
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium,
                        )
                    }
                }
                Column(Modifier.weight(1f).padding(start = GAP.dp)) {
                    BasicText(wall.says, style = Body.copy(color = palette.text), overflow = TextOverflow.Ellipsis, maxLines = 1)
                    BasicText(wall.by, style = Label.copy(color = palette.quiet), overflow = TextOverflow.Ellipsis, maxLines = 2)
                }
            }
        }
        item {
            BasicText(
                "All are free to use and to change. They are cropped, and some are extended upwards. NASA does not endorse this app. The others are drawn by Cautley.",
                Modifier.padding(top = 16.dp), Label.copy(color = palette.quiet),
            )
        }
    }
}
