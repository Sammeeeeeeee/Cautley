package app.cautley

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import androidx.core.content.contentValuesOf
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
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
        Line("What’s new", palette) { visit("releases/tag/v$version") }
        Line("Report a problem", palette) {
            visit("issues/new?body=" + Uri.encode("\n\n${phone(version)}"))
        }
        Line("Source code", palette) { visit("") }
        Line("Licences", palette) { enter(Room.Source) }
        Line("Wallpaper credits", palette) { enter(Room.Credits) }
        Line("Debugging", palette) { enter(Room.Debugging) }
    }
}

private fun phone(version: String) = "Cautley $version, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}"

/** What helps to find out why something goes wrong. */
@Composable
fun DebuggingRoom(apps: Apps, palette: Palette, back: () -> Unit, tell: (Note) -> Unit) = Hall("Debugging", palette, back) {
    val context = LocalContext.current
    val version = version()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(ending())) {
        Line("Export usage data", palette) {
            if (!busy) scope.launch {
                busy = true
                val file = context.download("Cautley ${LocalDate.now()}.txt", "${phone(version)}\n${apps.report()}")
                busy = false
                tell(Note(if (file == null) "The file can’t be saved" else "Saved in Downloads"))
                if (file != null) context.go(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, file).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
            }
        }
    }
}

/** Puts a file with this [text] into Downloads, where it can be found by hand as well. */
private suspend fun Context.download(name: String, text: String): Uri? = withContext(NonCancellable + Dispatchers.IO) {
    runCatching {
        val file = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValuesOf(MediaStore.Downloads.DISPLAY_NAME to name, MediaStore.Downloads.MIME_TYPE to "text/plain"))!!
        runCatching { contentResolver.openOutputStream(file)!!.use { it.write(text.toByteArray()) } }.onFailure { contentResolver.delete(file, null, null) }.getOrThrow()
        file
    }.getOrNull()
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

/** What is in the public domain has no licence to read, only a page of its own. */
enum class Terms(@RawRes val text: Int = 0) { Apache(R.raw.apache), Ofl(R.raw.ofl), Free, By }

/** The names and years are those written in the fonts themselves. */
private val FONTS = listOf(
    Work("Geist", "2024 The Geist Project Authors", Terms.Ofl, "https://github.com/vercel/geist-font", R.font.geist, 600),
    Work("Familjen Grotesk", "2021 The Familjen Grotesk Project Authors", Terms.Ofl, "https://github.com/Familjen-Sthlm/Familjen-Grotesk", R.font.familjen, 600),
    Work("Bricolage Grotesque", "2022 The Bricolage Grotesque Project Authors", Terms.Ofl, "https://github.com/ateliertriay/bricolage", R.font.bricolage, 700),
    Work("Fraunces", "2020 The Fraunces Project Authors", Terms.Ofl, "https://github.com/undercasetype/Fraunces", R.font.fraunces, 600),
    Work("Unbounded", "2022 The Unbounded Project Authors", Terms.Ofl, "https://github.com/googlefonts/unbounded", R.font.unbounded, 600),
    Work("Big Shoulders", "2019 The Big Shoulders Project Authors", Terms.Ofl, "https://github.com/xotypeco/big_shoulders", R.font.shoulders, 800),
    Work("Doto", "2024 The Doto Project Authors", Terms.Ofl, "https://github.com/oliverlalan/Doto", R.font.doto, 900),
    Work("Bagel Fat One", "2022 The Bagel Fat Project Authors", Terms.Ofl, "https://github.com/JAMO-TYPEFACE/BagelFat", R.font.bagel),
)

/** Everything in the release's runtime classpath. What only comes along with something else is under its maker. */
private val CODE = listOf(
    Work("Jetpack Compose and AndroidX", "The Android Open Source Project", Terms.Apache, "https://github.com/androidx/androidx"),
    Work("Kotlin", "JetBrains and contributors", Terms.Apache, "https://github.com/JetBrains/kotlin"),
    Work("Kotlin coroutines and serialization", "JetBrains and contributors", Terms.Apache, "https://github.com/Kotlin/kotlinx.coroutines"),
    Work("Guava ListenableFuture", "The Guava Authors", Terms.Apache, "https://github.com/google/guava"),
    Work("JSpecify", "The JSpecify Authors", Terms.Apache, "https://github.com/jspecify/jspecify"),
    Work("Depth Anything V2", "Lihe Yang and others", Terms.Apache, "https://github.com/DepthAnything/Depth-Anything-V2"),
    // By itself, and by its licence, which asks to be told of along with it.
    Work("Open-Meteo, CC BY 4.0", "Open-Meteo.com", Terms.By, "https://open-meteo.com/en/licence"),
    Work("tz database", "IANA", Terms.Free, "https://www.iana.org/time-zones"),
    Work("LiveLab", "Clayton Shepard, Ahmad Rahmati, Chad Tossell, Lin Zhong and Phillip Kortum", Terms.By, "https://yecl.org/livelab/"),
    Work("NOAA Solar Calculator", "NOAA", Terms.Free, "https://gml.noaa.gov/grad/solcalc/"),
)

@Composable
fun SourceRoom(palette: Palette, back: () -> Unit, read: (Work) -> Unit) = Hall("Licences", palette, back) {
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
            }
        }
    }
}

private fun Work.face() = FontFamily(if (weight == null) Font(font) else Font(font, variationSettings = FontVariation.Settings(FontVariation.weight(weight))))

/** The licence word for word, as all of them ask. */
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
fun CreditRoom(palette: Palette, back: () -> Unit) = Hall("Wallpaper credits", palette, back) {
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
    }
}
